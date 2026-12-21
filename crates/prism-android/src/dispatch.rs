use std::path::PathBuf;

use prism_core::events::{BatchEntry, CaptureSource, SniffedStream};
use prism_core::grabber::GrabberConfig;
use prism_core::huggingface::{AddModel, RepoFile, RepoKind};
use prism_core::manager::{
    BatchDecision, CaptureDecision, ItemPatch, NewItem, StartMode, VideoDecision,
};
use prism_core::media::{MediaInfo, MediaRequest};
use prism_core::model::{Category, Queue};
use prism_send::{SendItem, names};
use prism_torrent::TorrentSource;
use serde::Deserialize;
use serde_json::{Value, json};

use crate::{AndroidApp, send_config};

type RpcResult = Result<Value, String>;

fn err(e: impl std::fmt::Display) -> String {
    e.to_string()
}

fn parse<T: for<'de> Deserialize<'de>>(args_json: &str) -> Result<T, String> {
    if args_json.trim().is_empty() {
        serde_json::from_str("{}").map_err(err)
    } else {
        serde_json::from_str(args_json).map_err(err)
    }
}

pub(crate) async fn handle(app: &AndroidApp, method: &str, args_json: &str) -> RpcResult {
    let core = &app.core;
    match method {
        "bootstrap" => Ok(json!(core.bootstrap())),
        "updateSettings" => {
            #[derive(Deserialize)]
            struct Args {
                patch: Value,
            }
            let a: Args = parse(args_json)?;
            let s = core.update_settings(&a.patch).map_err(err)?;
            Ok(json!(s))
        }
        "toggleSpeedLimiter" => Ok(json!(core.toggle_speed_limiter().map_err(err)?)),
        "statistics" => Ok(json!(core.statistics().map_err(err)?)),
        "clearStatistics" => {
            core.clear_statistics().map_err(err)?;
            Ok(Value::Null)
        }
        "freeSpace" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(prism_core::platform::available_space(&a.path)))
        }
        "extractClipboardUrls" => {
            #[derive(Deserialize)]
            struct Args {
                text: String,
            }
            let a: Args = parse(args_json)?;
            let exts = core.settings().capture.extensions;
            Ok(json!(prism_core::clipboard::extract_urls(&a.text, &exts)))
        }

        // ---- Add / Capture ----
        "addUrl" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                url: String,
                referer: Option<String>,
                username: Option<String>,
                password: Option<String>,
                file_name: Option<String>,
                cookies: Option<String>,
                user_agent: Option<String>,
                #[serde(default)]
                headers: Vec<(String, String)>,
            }
            let a: Args = parse(args_json)?;
            let url = a.url.trim().to_string();
            if url.is_empty() {
                return Err("Enter an address".into());
            }
            if !(url.contains("://") || url.starts_with("magnet:")) {
                return Err(
                    "The address must start with http://, https://, ftp:// or magnet:".into(),
                );
            }
            let n = NewItem {
                url,
                referer: a.referer,
                username: a.username.filter(|u| !u.is_empty()),
                password: a.password,
                file_name: a.file_name.filter(|f| !f.is_empty()),
                cookies: a.cookies,
                user_agent: a.user_agent,
                headers: a.headers,
                ..Default::default()
            };
            Ok(json!(core.capture(n, CaptureSource::Manual)))
        }
        "getCapture" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.pending_capture(&a.id)))
        }
        "confirmCapture" => {
            let d: CaptureDecision = parse(args_json)?;
            Ok(json!(core.confirm_capture(d).map_err(err)?))
        }
        "cancelCapture" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.cancel_capture(&a.id);
            Ok(Value::Null)
        }
        "reprobeCapture" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                username: Option<String>,
                password: Option<String>,
            }
            let a: Args = parse(args_json)?;
            core.reprobe_capture(&a.id, a.username, a.password);
            Ok(Value::Null)
        }

        // ---- Batch & ZIP peek ----
        "batchFromPattern" => {
            #[derive(Deserialize)]
            struct Args {
                pattern: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.batch_from_pattern(&a.pattern).map_err(err)?))
        }
        "batchFromText" => {
            #[derive(Deserialize)]
            struct Args {
                text: String,
            }
            let a: Args = parse(args_json)?;
            let entries: Vec<BatchEntry> = a
                .text
                .split_whitespace()
                .filter(|t| t.contains("://") || t.starts_with("magnet:"))
                .map(|u| BatchEntry {
                    url: u.to_string(),
                    ..Default::default()
                })
                .collect();
            if entries.is_empty() {
                return Err("No addresses found".into());
            }
            Ok(json!(core.open_batch("Links from text".into(), None, entries)))
        }
        "getBatch" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.pending_batch(&a.id)))
        }
        "batchLinkSize" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                url: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.batch_link_size(&a.id, &a.url).await))
        }
        "confirmBatch" => {
            let d: BatchDecision = parse(args_json)?;
            Ok(json!(core.confirm_batch(d).map(|v| v.len()).map_err(err)?))
        }
        "cancelBatch" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.cancel_batch(&a.id);
            Ok(Value::Null)
        }
        "zipContents" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.zip_contents(&a.id).await.map_err(err)?))
        }
        "extractZipFile" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                index: u32,
                dir: PathBuf,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(
                core.extract_zip_file(&a.id, a.index, &a.dir)
                    .await
                    .map_err(err)?
            ))
        }
        "cancelZipFile" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                index: u32,
            }
            let a: Args = parse(args_json)?;
            core.cancel_zip_file(&a.id, a.index);
            Ok(Value::Null)
        }

        // ---- Video ----
        "openVideoUrl" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                url: String,
                title: Option<String>,
                #[serde(default)]
                streams: Vec<SniffedStream>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.open_video(a.url, a.title, a.streams, None)))
        }
        "getVideo" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.pending_video(&a.id)))
        }
        "probeVideo" => {
            #[derive(Deserialize)]
            struct Args {
                url: String,
            }
            let a: Args = parse(args_json)?;
            core.probe_video_for_window(&a.url)
                .await
                .map_err(|e| format!("{e:#}"))
        }
        "confirmVideo" => {
            let d: VideoDecision = parse(args_json)?;
            Ok(json!(core.confirm_video(d).map(|v| v.len()).map_err(err)?))
        }
        "cancelVideo" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.cancel_video(&a.id);
            Ok(Value::Null)
        }
        "videoFileExists" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                save_dir: Option<PathBuf>,
                file_name: String,
                audio: bool,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.video_file_exists(a.save_dir, &a.file_name, a.audio)))
        }
        "addStream" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                stream: SniffedStream,
                page_url: Option<String>,
                title: Option<String>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(
                core.add_stream(a.stream, a.page_url, a.title, StartMode::Now)
                    .map_err(err)?
            ))
        }
        "toolStatus" => Ok(core.tool_status().await),

        // ---- Torrents ----
        "inspectTorrent" => {
            #[derive(Deserialize)]
            struct Args {
                source: TorrentSource,
            }
            let a: Args = parse(args_json)?;
            let meta = core
                .inspect_torrent(a.source)
                .await
                .map_err(|e| format!("{e:#}"))?;
            Ok(json!(meta))
        }
        "readTorrentFile" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            let bytes = tokio::fs::read(&a.path).await.map_err(err)?;
            Ok(json!(TorrentSource::File(bytes)))
        }
        "addTorrent" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                source: TorrentSource,
                name: String,
                size: Option<u64>,
                only_files: Option<Vec<usize>>,
                save_dir: Option<PathBuf>,
                category: Option<String>,
                mode: Option<StartMode>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(
                core.add_torrent(
                    a.source,
                    a.name,
                    a.size,
                    a.only_files,
                    a.save_dir,
                    a.category,
                    a.mode.unwrap_or_default(),
                )
                .map_err(err)?
            ))
        }
        "torrentFiles" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            let (meta, selected) = core
                .torrent_files(&a.id)
                .await
                .map_err(|e| format!("{e:#}"))?;
            Ok(json!({ "meta": meta, "selected": selected }))
        }
        "setTorrentFiles" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                files: Vec<usize>,
            }
            let a: Args = parse(args_json)?;
            core.set_torrent_files(&a.id, a.files)
                .await
                .map_err(|e| format!("{e:#}"))?;
            Ok(Value::Null)
        }

        // ---- Hugging Face ----
        "hfContext" => Ok(json!(core.hf_context())),
        "hfRepo" => {
            #[derive(Deserialize)]
            struct Args {
                input: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.hf_repo(&a.input).await.map_err(err)?))
        }
        "hfSearch" => {
            #[derive(Deserialize)]
            struct Args {
                query: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.hf_search(&a.query).await.map_err(err)?))
        }
        "hfPresent" => {
            #[derive(Deserialize)]
            struct Args {
                kind: RepoKind,
                id: String,
                sha: String,
                folder: PathBuf,
                files: Vec<RepoFile>,
            }
            let a: Args = parse(args_json)?;
            let c = core.clone();
            let res = tokio::task::spawn_blocking(move || {
                c.hf_present(a.kind, &a.id, &a.sha, &a.folder, &a.files)
            })
            .await
            .map_err(err)?;
            Ok(json!(res))
        }
        "hfAdd" => {
            let a: AddModel = parse(args_json)?;
            Ok(json!(core.hf_add(a).map_err(err)?))
        }

        // ---- Item control ----
        "startItems" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
            }
            let a: Args = parse(args_json)?;
            core.start_items(&a.ids);
            Ok(Value::Null)
        }
        "pauseItems" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
            }
            let a: Args = parse(args_json)?;
            core.pause_items(&a.ids);
            Ok(Value::Null)
        }
        "pauseAll" => {
            core.pause_all();
            Ok(Value::Null)
        }
        "resumeAll" => {
            core.resume_all();
            Ok(Value::Null)
        }
        "deleteItems" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                ids: Vec<String>,
                delete_files: bool,
                permanent: bool,
            }
            let a: Args = parse(args_json)?;
            core.delete_items(&a.ids, a.delete_files, a.permanent)
                .await
                .map_err(err)?;
            Ok(Value::Null)
        }
        "restoreItems" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
            }
            let a: Args = parse(args_json)?;
            core.restore_items(&a.ids);
            Ok(Value::Null)
        }
        "emptyTrash" => {
            core.empty_trash().await.map_err(err)?;
            Ok(Value::Null)
        }
        "removeCompleted" => {
            core.remove_completed().await.map_err(err)?;
            Ok(Value::Null)
        }
        "redownload" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.redownload(&a.id).map_err(err)?;
            Ok(Value::Null)
        }
        "updateItem" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                patch: ItemPatch,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.update_item(&a.id, a.patch).map_err(err)?))
        }
        "itemDetails" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.item_details(&a.id)))
        }
        "setPinned" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
                pinned: bool,
            }
            let a: Args = parse(args_json)?;
            core.set_pinned(&a.ids, a.pinned);
            Ok(Value::Null)
        }
        "extractItem" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
                password: Option<String>,
                remember: Option<bool>,
            }
            let a: Args = parse(args_json)?;
            let out = core
                .extract_item(&a.id, a.password, a.remember.unwrap_or(false))
                .await
                .map_err(|e| format!("{e:#}"))?;
            Ok(json!(out))
        }
        "moveToFolder" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
                dir: String,
            }
            let a: Args = parse(args_json)?;
            let c = core.clone();
            let res = tokio::task::spawn_blocking(move || {
                c.move_to_folder(&a.ids, std::path::Path::new(&a.dir))
            })
            .await
            .map_err(err)?;
            Ok(json!(res))
        }
        "missingFiles" => {
            let c = core.clone();
            let res = tokio::task::spawn_blocking(move || c.missing_files())
                .await
                .map_err(err)?;
            Ok(json!(res))
        }
        "removeDeletedFiles" => Ok(json!(core.remove_deleted_files().await)),
        "removeOldFinished" => Ok(json!(core.remove_old_finished().await)),

        // ---- Queues & Categories ----
        "assignToQueue" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                ids: Vec<String>,
                queue_id: Option<String>,
            }
            let a: Args = parse(args_json)?;
            core.assign_to_queue(&a.ids, a.queue_id);
            Ok(Value::Null)
        }
        "moveInQueue" => {
            #[derive(Deserialize)]
            struct Args {
                ids: Vec<String>,
                delta: i64,
            }
            let a: Args = parse(args_json)?;
            core.move_in_queue(&a.ids, a.delta);
            Ok(Value::Null)
        }
        "upsertQueue" => {
            #[derive(Deserialize)]
            struct Args {
                queue: Queue,
            }
            let a: Args = parse(args_json)?;
            let r = core.upsert_queue(a.queue).map_err(err)?;
            core.arm_wake_timers();
            Ok(json!(r))
        }
        "deleteQueue" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.delete_queue(&a.id).map_err(err)?))
        }
        "startQueue" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.start_queue(&a.id);
            Ok(Value::Null)
        }
        "stopQueue" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.stop_queue(&a.id);
            Ok(Value::Null)
        }
        "nextScheduleRuns" => Ok(json!(core.next_schedule_runs())),
        "cancelPostAction" => {
            core.cancel_post_action();
            Ok(Value::Null)
        }
        "upsertCategory" => {
            #[derive(Deserialize)]
            struct Args {
                category: Category,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.upsert_category(a.category).map_err(err)?))
        }
        "deleteCategory" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.delete_category(&a.id).map_err(err)?))
        }

        // ---- Grabber ----
        "grabberProjects" => Ok(json!(core.grabber_projects())),
        "startGrabber" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                project_id: Option<String>,
                name: String,
                config: GrabberConfig,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(
                core.start_grabber(a.project_id, a.name, a.config)
                    .map_err(err)?
            ))
        }
        "stopGrabber" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                project_id: String,
            }
            let a: Args = parse(args_json)?;
            core.stop_grabber(&a.project_id);
            Ok(Value::Null)
        }
        "deleteGrabberProject" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                project_id: String,
            }
            let a: Args = parse(args_json)?;
            core.delete_grabber_project(&a.project_id).map_err(err)?;
            Ok(Value::Null)
        }
        "downloadGrabbed" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                project_id: String,
                urls: Vec<String>,
                save_dir: Option<PathBuf>,
                #[serde(default)]
                keep_structure: bool,
                mode: Option<StartMode>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(
                core.download_grabbed(
                    &a.project_id,
                    &a.urls,
                    a.save_dir,
                    a.keep_structure,
                    a.mode.unwrap_or(StartMode::Now),
                )
                .map(|v| v.len())
                .map_err(err)?
            ))
        }

        // ---- Media Tools ----
        "mediaInspect" => {
            #[derive(Deserialize)]
            struct Args {
                paths: Vec<PathBuf>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.media_inspect(a.paths).await))
        }
        "mediaPlan" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                files: Vec<MediaInfo>,
                target_bytes: u64,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(core.media_plan(&a.files, a.target_bytes)))
        }
        "mediaStart" => {
            let req: MediaRequest = parse(args_json)?;
            Ok(json!(core.media_start(req).map_err(err)?))
        }
        "mediaCancel" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            core.media_cancel(&a.id);
            Ok(Value::Null)
        }
        "mediaJobs" => Ok(json!(core.media_jobs())),
        "mediaClear" => Ok(json!(core.media_clear())),

        // ---- Prism Send ----
        "sendStart" => {
            if core.settings().send.alias.trim().is_empty() {
                let _ = core.update_settings(&json!({ "send": { "alias": names::random_name() } }));
            }
            app.send
                .start(send_config(core))
                .await
                .map_err(|e| format!("{e:#}"))?;
            Ok(send_snapshot(app))
        }
        "sendStop" => {
            app.send.stop().await;
            Ok(Value::Null)
        }
        "sendSnapshot" => Ok(send_snapshot(app)),
        "sendRefresh" => {
            app.send.refresh();
            Ok(Value::Null)
        }
        "sendAddDevice" => {
            #[derive(Deserialize)]
            struct Args {
                address: String,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(app.send.add_device(&a.address).await?))
        }
        "sendRemoveDevice" => {
            #[derive(Deserialize)]
            struct Args {
                id: String,
            }
            let a: Args = parse(args_json)?;
            app.send.remove_device(&a.id);
            Ok(Value::Null)
        }
        "sendItems" => {
            #[derive(Deserialize)]
            struct Args {
                devices: Vec<String>,
                items: Vec<SendItem>,
            }
            let a: Args = parse(args_json)?;
            Ok(json!(app.send.send(&a.devices, a.items)?))
        }
        "sendPin" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                transfer_id: String,
                pin: Option<String>,
            }
            let a: Args = parse(args_json)?;
            app.send.provide_pin(&a.transfer_id, a.pin);
            Ok(Value::Null)
        }
        "sendCancel" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                transfer_id: String,
            }
            let a: Args = parse(args_json)?;
            app.send.cancel(&a.transfer_id).await;
            Ok(Value::Null)
        }
        "sendRespond" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Args {
                request_id: String,
                accept: bool,
                files: Option<Vec<String>>,
            }
            let a: Args = parse(args_json)?;
            app.send.respond(&a.request_id, a.accept, a.files);
            Ok(Value::Null)
        }
        "sendClearHistory" => {
            app.send.clear_history();
            Ok(Value::Null)
        }

        // ---- Import / Export / Lifecycle ----
        "exportList" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            std::fs::write(&a.path, core.export_list().map_err(err)?).map_err(err)?;
            Ok(Value::Null)
        }
        "importList" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            let text = std::fs::read_to_string(&a.path).map_err(err)?;
            Ok(json!(core.import_list(&text).map_err(err)?))
        }
        "exportSettings" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            std::fs::write(&a.path, core.export_settings().map_err(err)?).map_err(err)?;
            Ok(Value::Null)
        }
        "importSettings" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            let text = std::fs::read_to_string(&a.path).map_err(err)?;
            Ok(json!(core.import_settings(&text).map_err(err)?))
        }
        "exportDiagnostics" => {
            #[derive(Deserialize)]
            struct Args {
                path: PathBuf,
            }
            let a: Args = parse(args_json)?;
            core.export_diagnostics(&a.path).map_err(err)?;
            Ok(Value::Null)
        }
        "shutdown" => {
            app.send.stop().await;
            core.shutdown().await;
            Ok(Value::Null)
        }
        other => Err(format!("unknown method: {other}")),
    }
}

fn send_snapshot(app: &AndroidApp) -> Value {
    let s = app.core.settings();
    json!({
        "status": app.send.status(),
        "devices": app.send.devices(),
        "transfers": app.send.transfers(),
        "history": app.send.history(),
        "request": app.send.pending_request(),
        "folder": s.send.receive_dir(&s.downloads),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use prism_core::manager::{Core, CoreOptions};
    use prism_send::SendService;
    use prism_testserver::{ServerConfig, TestServer, expected_sha256, sha256_hex};
    use std::sync::Arc;
    use std::time::Duration;

    async fn test_app(dir: &std::path::Path) -> AndroidApp {
        let rt = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let core = Core::start(CoreOptions {
            data_dir: dir.join("data"),
            ipc: false,
            clipboard: false,
        })
        .await
        .unwrap();
        let send = Arc::new(SendService::new());
        AndroidApp {
            rt,
            core,
            send,
            vm: None,
            bridge: None,
        }
    }

    #[tokio::test(flavor = "multi_thread", worker_threads = 2)]
    async fn full_bridge_roundtrip_download_batch_queues_settings_and_send() {
        let tmp = tempfile::tempdir().unwrap();
        let dl_dir = tmp.path().join("downloads");
        std::fs::create_dir_all(&dl_dir).unwrap();

        let app = test_app(tmp.path()).await;
        let server = TestServer::start(ServerConfig::default()).await.unwrap();
        let url = format!("http://{}/file/sample.bin?size=262144&seed=42", server.addr());

        // 1. Bootstrap & update settings
        let boot = handle(&app, "bootstrap", "{}").await.unwrap();
        assert_eq!(boot["version"], prism_core::APP_VERSION);

        let updated = handle(
            &app,
            "updateSettings",
            &json!({
                "patch": {
                    "downloads": { "defaultDir": dl_dir, "defaultConnections": 4 },
                    "proxy": { "mode": "none", "address": "" },
                    "appearance": { "theme": "dark", "accent": "cyan" }
                }
            })
            .to_string(),
        )
        .await
        .unwrap();
        assert_eq!(updated["downloads"]["defaultConnections"], 4);
        assert_eq!(updated["appearance"]["accent"], "cyan");

        // 2. Capture -> Confirm -> Wait for multi-segment completion -> Verify SHA-256
        let cap = handle(&app, "addUrl", &json!({ "url": url }).to_string())
            .await
            .unwrap();
        let cap_id = cap["id"].as_str().unwrap().to_string();

        let item = handle(
            &app,
            "confirmCapture",
            &json!({
                "id": cap_id,
                "fileName": "sample.bin",
                "saveDir": dl_dir,
                "category": "other",
                "mode": { "type": "now" }
            })
            .to_string(),
        )
        .await
        .unwrap();
        let item_id = item["id"].as_str().unwrap().to_string();

        let mut completed = false;
        for _ in 0..80 {
            let det = handle(&app, "itemDetails", &json!({ "id": item_id }).to_string())
                .await
                .unwrap();
            if det["item"]["status"] == "completed" {
                completed = true;
                break;
            }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
        assert!(completed, "download did not complete in time");

        let disk_bytes = std::fs::read(dl_dir.join("sample.bin")).unwrap();
        assert_eq!(disk_bytes.len(), 262_144);
        let actual_hex = sha256_hex(&disk_bytes);
        assert_eq!(actual_hex, expected_sha256(42, 262_144));

        // 3. Batch pattern expansion
        let batch = handle(
            &app,
            "batchFromPattern",
            &json!({ "pattern": format!("http://{}/file/p[1-3].bin?size=1024", server.addr()) }).to_string(),
        )
        .await
        .unwrap();
        assert_eq!(batch["entries"].as_array().unwrap().len(), 3);
        handle(
            &app,
            "cancelBatch",
            &json!({ "id": batch["id"] }).to_string(),
        )
        .await
        .unwrap();

        // 4. Queues, Categories, Stats & Clipboard extraction
        let queues = handle(
            &app,
            "upsertQueue",
            &json!({ "queue": { "id": "", "name": "Night", "maxConcurrent": 2 } }).to_string(),
        )
        .await
        .unwrap();
        assert!(queues.as_array().unwrap().iter().any(|q| q["name"] == "Night"));

        let cats = handle(
            &app,
            "upsertCategory",
            &json!({ "category": { "id": "", "name": "Custom", "extensions": ["bin"] } }).to_string(),
        )
        .await
        .unwrap();
        assert!(cats.as_array().unwrap().iter().any(|c| c["name"] == "Custom"));

        let extracted = handle(
            &app,
            "extractClipboardUrls",
            &json!({ "text": "check https://example.com/archive.zip and magnet:?xt=urn:btih:123" }).to_string(),
        )
        .await
        .unwrap();
        assert_eq!(extracted.as_array().unwrap().len(), 2);

        let stats = handle(&app, "statistics", "{}").await.unwrap();
        assert!(stats["total"]["files"].as_u64().unwrap() >= 1);

        // 5. Prism Send snapshot
        let snap = handle(&app, "sendSnapshot", "{}").await.unwrap();
        assert_eq!(snap["status"]["running"], false);

        handle(&app, "shutdown", "{}").await.unwrap();
        // Drop AndroidApp (which owns its own Tokio Runtime) off the test runtime worker.
        std::thread::spawn(move || drop(app)).join().unwrap();
    }
}
