//! Serial lane for mpv work that does not have to run on the event thread.
//!
//! The mpv event thread must keep draining `mpv_wait_event`. If it blocks inside another mpv call
//! — a vendor decoder can hold the core lock forever — `FILE_LOADED` / `END_FILE` / `SHUTDOWN`
//! stop being delivered and every layer above sees a silent engine instead of a failure. Video
//! output re-arming only verifies and re-applies `vid`, so it runs here instead.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Sender};
use std::sync::Mutex;
use std::thread::JoinHandle;

use crate::nlog;

#[derive(Clone, Copy)]
pub enum WorkItem {
    /// Re-apply `vid` after the render context came up late.
    RearmVideo,
    /// Re-check whether the VO dropped video and re-arm it if needed.
    VoCheck,
}

static WORK_SENDER: Mutex<Option<Sender<WorkItem>>> = Mutex::new(None);
static WORK_THREAD: Mutex<Option<JoinHandle<()>>> = Mutex::new(None);
static WORK_EXIT: AtomicBool = AtomicBool::new(false);

/// Queues [item] on the work lane, starting it lazily.
///
/// A lane that was abandoned at teardown (its worker still blocked inside mpv) is replaced: the
/// stale sender is dropped and a fresh worker is spawned, so the next session keeps its VO checks.
pub fn request(item: WorkItem) {
    let mut guard = match WORK_SENDER.lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    if guard.is_none() {
        *guard = spawn();
    }
    if let Some(sender) = guard.as_ref() {
        let _ = sender.send(item);
    }
}

fn spawn() -> Option<Sender<WorkItem>> {
    let (sender, receiver) = mpsc::channel::<WorkItem>();
    WORK_EXIT.store(false, Ordering::Release);
    let thread = std::thread::Builder::new()
        .name("gyro-mpvwork".into())
        .spawn(move || {
            while let Ok(item) = receiver.recv() {
                if WORK_EXIT.load(Ordering::Acquire) {
                    break;
                }
                match item {
                    WorkItem::RearmVideo => {
                        crate::events::rearm_video_output();
                    }
                    WorkItem::VoCheck => {
                        crate::events::maybe_rearm_video_output();
                    }
                }
            }
            nlog("gyro-mpvwork: 已退出");
        })
        .ok()?;
    if let Ok(mut lock) = WORK_THREAD.lock() {
        *lock = Some(thread);
    }
    Some(sender)
}

/// Stops the lane at teardown.
///
/// A worker still blocked inside mpv is detached, never joined: waiting for it would reproduce the
/// hang this lane exists to avoid. Its thread handle is dropped and the next [request] starts a
/// fresh worker.
pub fn stop() {
    WORK_EXIT.store(true, Ordering::Release);
    if let Ok(mut sender) = WORK_SENDER.lock() {
        *sender = None;
    }
    if let Ok(mut thread) = WORK_THREAD.lock() {
        if let Some(handle) = thread.take() {
            if handle.is_finished() {
                let _ = handle.join();
            } else {
                nlog("gyro-mpvwork: 工作线程仍卡在 mpv 内，放弃 join（泄漏该线程，不阻塞退出）");
            }
        }
    }
}
