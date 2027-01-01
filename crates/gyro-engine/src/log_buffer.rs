//! In-process bounded native log ring buffer for in-app diagnostics export and feedback

use std::collections::VecDeque;
use std::sync::{Mutex, OnceLock};

use crate::monotonic_ms;

const MAX_LINES: usize = 1500;
const MAX_BYTES: usize = 256 * 1024;
const MAX_LINE_BYTES: usize = 2048;

pub struct LogRingBuffer {
    entries: VecDeque<String>,
    total_bytes: usize,
    max_lines: usize,
    max_bytes: usize,
}

impl LogRingBuffer {
    pub const fn new() -> Self {
        Self::with_limits(MAX_LINES, MAX_BYTES)
    }

    pub const fn with_limits(max_lines: usize, max_bytes: usize) -> Self {
        Self {
            entries: VecDeque::new(),
            total_bytes: 0,
            max_lines,
            max_bytes,
        }
    }

    pub fn push(&mut self, prio: i32, elapsed_ms: u128, msg: &str) {
        let level = prio_label(prio);
        let secs = elapsed_ms / 1000;
        let millis = elapsed_ms % 1000;
        for raw_line in msg.lines() {
            let trimmed = raw_line.trim_end();
            if trimmed.is_empty() {
                continue;
            }
            let body = truncate_utf8(trimmed, MAX_LINE_BYTES);
            let formatted = format!("+{secs:>5}.{millis:03}s {level} {body}");
            let len = formatted.len();
            self.entries.push_back(formatted);
            self.total_bytes += len;
            self.evict_excess();
        }
    }

    pub fn snapshot(&self) -> String {
        if self.entries.is_empty() {
            return String::new();
        }
        let mut out = String::with_capacity(self.total_bytes + self.entries.len());
        for (idx, line) in self.entries.iter().enumerate() {
            if idx > 0 {
                out.push('\n');
            }
            out.push_str(line);
        }
        out
    }

    pub fn clear(&mut self) {
        self.entries.clear();
        self.total_bytes = 0;
    }

    fn evict_excess(&mut self) {
        while self.entries.len() > self.max_lines
            || (self.total_bytes > self.max_bytes && self.entries.len() > 1)
        {
            if let Some(oldest) = self.entries.pop_front() {
                self.total_bytes = self.total_bytes.saturating_sub(oldest.len());
            } else {
                break;
            }
        }
    }
}

impl Default for LogRingBuffer {
    fn default() -> Self {
        Self::new()
    }
}

fn prio_label(prio: i32) -> &'static str {
    match prio {
        6.. => "E",
        5 => "W",
        4 => "I",
        3 => "D",
        _ => "V",
    }
}

fn truncate_utf8(s: &str, max_bytes: usize) -> &str {
    if s.len() <= max_bytes {
        return s;
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    &s[..end]
}

static G_LOG_BUFFER: OnceLock<Mutex<LogRingBuffer>> = OnceLock::new();

fn log_buffer() -> &'static Mutex<LogRingBuffer> {
    G_LOG_BUFFER.get_or_init(|| Mutex::new(LogRingBuffer::new()))
}

pub fn record(prio: i32, msg: &str) {
    let elapsed_ms = monotonic_ms();
    if let Ok(mut buf) = log_buffer().lock() {
        buf.push(prio, elapsed_ms, msg);
    }
}

pub fn snapshot() -> String {
    log_buffer()
        .lock()
        .map(|buf| buf.snapshot())
        .unwrap_or_default()
}

pub fn clear() {
    if let Ok(mut buf) = log_buffer().lock() {
        buf.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::LogRingBuffer;

    #[test]
    fn evicts_oldest_when_exceeding_line_limit() {
        let mut buf = LogRingBuffer::with_limits(3, 64 * 1024);
        for i in 1..=5 {
            buf.push(4, i * 100, &format!("line-{i}"));
        }
        let text = buf.snapshot();
        assert!(!text.contains("line-1"));
        assert!(!text.contains("line-2"));
        assert!(text.contains("line-3"));
        assert!(text.contains("line-4"));
        assert!(text.contains("line-5"));
    }

    #[test]
    fn evicts_oldest_when_exceeding_byte_budget() {
        let mut buf = LogRingBuffer::with_limits(100, 60);
        buf.push(5, 10, "first-entry-aaaaaaaaaa");
        buf.push(6, 20, "second-entry-bbbbbbbbbb");
        let text = buf.snapshot();
        assert!(!text.contains("first-entry"));
        assert!(text.contains("second-entry"));
    }

    #[test]
    fn splits_multiline_and_maps_priorities() {
        let mut buf = LogRingBuffer::with_limits(10, 4096);
        buf.push(6, 1250, "alpha\n\nbeta");
        buf.push(5, 2000, "warn-msg");
        let text = buf.snapshot();
        let lines: Vec<&str> = text.lines().collect();
        assert_eq!(lines.len(), 3);
        assert!(lines[0].contains(" E alpha"));
        assert!(lines[1].contains(" E beta"));
        assert!(lines[2].contains(" W warn-msg"));
    }

    #[test]
    fn clear_empties_snapshot() {
        let mut buf = LogRingBuffer::with_limits(10, 4096);
        buf.push(4, 1, "hello");
        assert!(!buf.snapshot().is_empty());
        buf.clear();
        assert!(buf.snapshot().is_empty());
    }
}
