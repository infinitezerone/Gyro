use bzip2::read::BzDecoder;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::cell::Cell;
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Component, Path, PathBuf};
use std::rc::Rc;

struct CountingReader<R> {
    inner: R,
    count: Rc<Cell<u64>>,
}

impl<R: Read> Read for CountingReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.inner.read(buf)?;
        self.count.set(self.count.get() + n as u64);
        Ok(n)
    }
}

fn safe_relative_path(path: &Path) -> io::Result<PathBuf> {
    let mut result = PathBuf::new();
    for part in path.components() {
        match part {
            Component::Normal(name) => result.push(name),
            Component::CurDir => (),
            _ => {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidData,
                    "Unsafe archive path",
                ))
            }
        }
    }
    Ok(result)
}

fn extract<F: FnMut(u64, u64) -> bool>(
    source: &Path,
    dest: &Path,
    mut progress: F,
) -> io::Result<bool> {
    let file = File::open(source)?;
    let total = file.metadata()?.len();
    let count = Rc::new(Cell::new(0));
    let reader = CountingReader {
        inner: file,
        count: count.clone(),
    };
    let mut archive = tar::Archive::new(BzDecoder::new(reader));
    let mut buffer = vec![0u8; 256 * 1024];
    for entry in archive.entries()? {
        let mut entry = entry?;
        let relative = safe_relative_path(&entry.path()?)?;
        let target = dest.join(relative);
        let kind = entry.header().entry_type();
        if kind.is_dir() {
            fs::create_dir_all(&target)?;
        } else if kind.is_file() {
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut output = File::create(target)?;
            loop {
                // Check cancellation even when UI updates are throttled by the caller.
                if !progress(count.get().min(total), total) {
                    return Ok(false);
                }
                let n = entry.read(&mut buffer)?;
                if n == 0 {
                    break;
                }
                output.write_all(&buffer[..n])?;
            }
        } else {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "Unsupported archive entry",
            ));
        }
    }
    // Read through the bzip2 trailer so checksum errors are detected.
    let mut decoder = archive.into_inner();
    io::copy(&mut decoder, &mut io::sink())?;
    Ok(progress(total, total))
}

#[no_mangle]
pub extern "system" fn Java_dev_gyro_core_data_repository_ModelArchiveNative_extract(
    mut env: JNIEnv,
    _class: JClass,
    source: JString,
    dest: JString,
    callback: JObject,
) -> jboolean {
    let result =
        std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<bool, String> {
            let source: String = env.get_string(&source).map_err(|e| e.to_string())?.into();
            let dest: String = env.get_string(&dest).map_err(|e| e.to_string())?.into();
            extract(Path::new(&source), Path::new(&dest), |read, total| {
                env.call_method(
                    &callback,
                    "onProgress",
                    "(JJ)Z",
                    &[JValue::Long(read as i64), JValue::Long(total as i64)],
                )
                .and_then(|v| v.z())
                .unwrap_or(false)
            })
            .map_err(|e| e.to_string())
        }));
    match result {
        Ok(Ok(true)) => JNI_TRUE,
        Ok(Ok(false)) => JNI_FALSE,
        Ok(Err(message)) => {
            let _ = env.throw_new("java/io/IOException", message);
            JNI_FALSE
        }
        Err(_) => {
            let _ = env.throw_new("java/io/IOException", "Native archive extraction failed");
            JNI_FALSE
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn extracts_and_cancels_streaming_archive() {
        use bzip2::write::BzEncoder;
        use bzip2::Compression;
        use std::sync::atomic::{AtomicU64, Ordering};
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let root = std::env::temp_dir().join(format!(
            "gyro-archive-test-{}-{}",
            std::process::id(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        fs::create_dir_all(&root).unwrap();
        let source = root.join("model.tar.bz2");
        let data = vec![42u8; 1024 * 1024];
        let encoder = BzEncoder::new(File::create(&source).unwrap(), Compression::fast());
        let mut tar = tar::Builder::new(encoder);
        let mut header = tar::Header::new_gnu();
        header.set_size(data.len() as u64);
        header.set_mode(0o644);
        header.set_cksum();
        tar.append_data(&mut header, "model/encoder.onnx", &data[..])
            .unwrap();
        tar.into_inner().unwrap().finish().unwrap();
        let dest = root.join("out");
        assert!(extract(&source, &dest, |read, total| read <= total).unwrap());
        assert_eq!(fs::read(dest.join("model/encoder.onnx")).unwrap(), data);
        assert!(!extract(&source, &root.join("cancelled"), |_, _| false).unwrap());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn rejects_unsafe_paths() {
        assert!(safe_relative_path(Path::new("../escape")).is_err());
        assert!(safe_relative_path(Path::new("/absolute")).is_err());
        assert!(safe_relative_path(Path::new("./model/encoder.onnx")).is_ok());
    }
}
