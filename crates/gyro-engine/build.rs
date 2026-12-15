use std::path::Path;

fn has_target_cc(target: &str) -> bool {
    let hyphen_key = format!("CC_{target}");
    let underscore_key = format!("CC_{}", target.replace('-', "_"));
    [
        hyphen_key.as_str(),
        underscore_key.as_str(),
        "TARGET_CC",
        "CC",
    ]
    .iter()
    .any(|key| std::env::var(key).is_ok_and(|v| !v.trim().is_empty()))
}

fn main() {
    println!("cargo:rustc-check-cfg=cfg(gyro_ffmpeg_stream)");
    println!("cargo:rerun-if-changed=c/ffmpeg_audio_stream.c");
    println!("cargo:rerun-if-changed=ffmpeg-include/libavformat/avformat.h");
    println!("cargo:rerun-if-env-changed=TARGET_CC");
    println!("cargo:rerun-if-env-changed=CC");

    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    let target = std::env::var("TARGET").unwrap_or_default();
    let header_path = Path::new("ffmpeg-include/libavformat/avformat.h");
    let c_src = Path::new("c/ffmpeg_audio_stream.c");

    if target_os == "android" && header_path.is_file() && c_src.is_file() && has_target_cc(&target)
    {
        cc::Build::new()
            .file(c_src)
            .include("ffmpeg-include")
            .flag_if_supported("-Wno-deprecated-declarations")
            .flag_if_supported("-Wno-unused-parameter")
            .compile("gyro_ffmpeg_audio");
        println!("cargo:rustc-cfg=gyro_ffmpeg_stream");
    }
}
