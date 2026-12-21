//! Android tool runner hook for `yt-dlp`, `ffmpeg`, and `ffprobe`.
//!
//! Android SELinux blocks executing downloaded binaries from writable app directories, so
//! `prism-android` registers a JNI-backed [`AndroidToolRunner`] that runs embedded Python
//! (`yt-dlp` via Chaquopy) and native `FFmpegKit` / `FFprobeKit`.

use std::path::Path;
use std::sync::{Arc, OnceLock};

use tokio::sync::mpsc::UnboundedSender;
use tokio_util::sync::CancellationToken;

use crate::error::{Result, VideoError};
use crate::tools::Tool;

pub const ANDROID_TOOL_PREFIX: &str = "/android-embedded/";

#[derive(Debug, Clone)]
pub struct ToolOutput {
    pub code: i32,
    pub stdout: String,
    pub stderr: String,
}

pub trait AndroidToolRunner: Send + Sync + 'static {
    fn is_available(&self, tool: Tool) -> bool;
    fn version(&self, tool: Tool) -> Option<String>;
    fn run_capture(&self, tool: Tool, args: &[String], timeout_secs: u64) -> Result<ToolOutput>;
    fn run_streaming(
        &self,
        tool: Tool,
        args: &[String],
        on_line: Box<dyn Fn(bool, String) + Send + Sync>,
        cancel: CancellationToken,
    ) -> Result<i32>;
}

static RUNNER: OnceLock<Arc<dyn AndroidToolRunner>> = OnceLock::new();

pub fn register_runner(runner: Arc<dyn AndroidToolRunner>) {
    let _ = RUNNER.set(runner);
}

pub fn runner() -> Option<&'static Arc<dyn AndroidToolRunner>> {
    RUNNER.get()
}

pub fn is_android_path(path: &Path) -> bool {
    path.to_str()
        .is_some_and(|s| s.starts_with(ANDROID_TOOL_PREFIX))
}

pub fn is_available(tool: Tool) -> bool {
    RUNNER.get().is_some_and(|r| r.is_available(tool))
}

pub fn version(tool: Tool) -> Option<String> {
    RUNNER.get().and_then(|r| r.version(tool))
}

pub async fn run_capture(tool: Tool, args: Vec<String>, timeout_secs: u64) -> Result<ToolOutput> {
    let Some(r) = RUNNER.get().cloned() else {
        return Err(VideoError::ToolMissing(tool));
    };
    tokio::task::spawn_blocking(move || r.run_capture(tool, &args, timeout_secs))
        .await
        .map_err(|e| VideoError::Other(e.to_string()))?
}

pub async fn run_streaming(
    tool: Tool,
    args: Vec<String>,
    tx: UnboundedSender<(bool, String)>,
    cancel: CancellationToken,
) -> Result<i32> {
    let Some(r) = RUNNER.get().cloned() else {
        return Err(VideoError::ToolMissing(tool));
    };
    tokio::task::spawn_blocking(move || {
        r.run_streaming(
            tool,
            &args,
            Box::new(move |is_err, line| {
                let _ = tx.send((is_err, line));
            }),
            cancel,
        )
    })
    .await
    .map_err(|e| VideoError::Other(e.to_string()))?
}
