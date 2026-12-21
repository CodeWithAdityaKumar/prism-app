import io
import json
import os
import sys
import threading

import certifi

# Ensure Python SSL uses certifi's CA bundle inside the Android sandbox.
os.environ.setdefault("SSL_CERT_FILE", certifi.where())
os.environ.setdefault("REQUESTS_CA_BUNDLE", certifi.where())

import yt_dlp
import yt_dlp.postprocessor.ffmpeg as _yt_ffmpeg
import yt_dlp.utils as _yt_utils
import yt_dlp.version

_cancel_lock = threading.Lock()
_cancelled_ids = set()
_run_lock = threading.Lock()
_sub_bridge = None
_hooked = False
_orig_popen_run = _yt_utils.Popen.run


def setup(data_dir: str, cache_dir: str, sub_bridge=None) -> None:
    global _sub_bridge, _hooked
    _sub_bridge = sub_bridge
    os.makedirs(data_dir, exist_ok=True)
    os.makedirs(cache_dir, exist_ok=True)
    os.environ["HOME"] = data_dir
    os.environ["XDG_CACHE_HOME"] = cache_dir
    os.environ["TMPDIR"] = cache_dir
    os.environ["TEMP"] = cache_dir
    os.environ["TMP"] = cache_dir
    try:
        os.chdir(cache_dir)
    except Exception:
        pass

    if not _hooked:
        _hooked = True
        _install_ffmpeg_hooks()


def _install_ffmpeg_hooks() -> None:
    def _android_determine_executables(self):
        return {
            "ffmpeg": "/android-embedded/ffmpeg",
            "ffprobe": "/android-embedded/ffprobe",
        }

    def _android_get_exe_version_output(exe, args):
        if _sub_bridge is not None and str(exe).startswith("/android-embedded/"):
            prog = "ffprobe" if "ffprobe" in str(exe) else "ffmpeg"
            raw = _sub_bridge.runSubprocess(prog, json.dumps(["-version", *args]))
            data = json.loads(str(raw))
            return (data.get("stdout") or "") + (data.get("stderr") or "")
        return ""

    def _android_popen_run(cls_or_cmd, *args, **kwargs):
        # Popen.run(args, ...) can be called on class or instance depending on yt-dlp version.
        cmd = cls_or_cmd if isinstance(cls_or_cmd, (list, tuple)) else (args[0] if args else None)
        if _sub_bridge is not None and isinstance(cmd, (list, tuple)) and cmd and str(cmd[0]).startswith("/android-embedded/"):
            prog = "ffprobe" if "ffprobe" in str(cmd[0]) else "ffmpeg"
            raw = _sub_bridge.runSubprocess(prog, json.dumps([str(x) for x in cmd[1:]]))
            data = json.loads(str(raw))
            return data.get("stdout", ""), data.get("stderr", ""), int(data.get("code", 1))
        return _orig_popen_run(cls_or_cmd, *args, **kwargs)

    _yt_ffmpeg.FFmpegPostProcessor._determine_executables = _android_determine_executables
    _yt_ffmpeg._get_exe_version_output = _android_get_exe_version_output
    _yt_utils.Popen.run = classmethod(lambda cls, cmd, *a, **kw: _android_popen_run(cmd, *a, **kw))


def version() -> str:
    return str(getattr(yt_dlp.version, "__version__", "unknown"))


def cancel(call_id: int) -> None:
    with _cancel_lock:
        _cancelled_ids.add(int(call_id))


def _is_cancelled(call_id: int) -> bool:
    with _cancel_lock:
        return int(call_id) in _cancelled_ids


def _clear_cancel(call_id: int) -> None:
    with _cancel_lock:
        _cancelled_ids.discard(int(call_id))


def _sanitize_args(args):
    out = []
    skip_next = False
    for a in args:
        if skip_next:
            skip_next = False
            continue
        if a == "--js-runtimes":
            skip_next = True
            continue
        out.append(a)
    return out


def run_capture(args_json: str) -> str:
    args = _sanitize_args(json.loads(args_json))
    out_buf = io.StringIO()
    err_buf = io.StringIO()
    code = 0
    with _run_lock:
        old_out, old_err = sys.stdout, sys.stderr
        try:
            sys.stdout = out_buf
            sys.stderr = err_buf
            try:
                yt_dlp.main(args)
            except SystemExit as exc:
                c = exc.code
                code = int(c) if isinstance(c, int) else (0 if c is None else 1)
            except Exception as exc:
                err_buf.write(f"\nERROR: {exc}\n")
                code = 1
        finally:
            sys.stdout = old_out
            sys.stderr = old_err
    return json.dumps({
        "code": code,
        "stdout": out_buf.getvalue(),
        "stderr": err_buf.getvalue(),
    })


class _LineStream(io.TextIOBase):
    def __init__(self, call_id: int, is_err: bool, callback):
        self.call_id = int(call_id)
        self.is_err = bool(is_err)
        self.callback = callback
        self._buf = ""

    def write(self, s: str) -> int:
        if _is_cancelled(self.call_id):
            raise KeyboardInterrupt("Cancelled by Prism")
        if not s:
            return 0
        self._buf += s.replace("\r", "\n")
        while "\n" in self._buf:
            line, self._buf = self._buf.split("\n", 1)
            self.callback.onLine(self.call_id, self.is_err, line)
        return len(s)

    def flush(self) -> None:
        if self._buf:
            self.callback.onLine(self.call_id, self.is_err, self._buf)
            self._buf = ""


def run_streaming(args_json: str, call_id: int, callback) -> int:
    args = _sanitize_args(json.loads(args_json))
    _clear_cancel(call_id)
    out_stream = _LineStream(call_id, False, callback)
    err_stream = _LineStream(call_id, True, callback)
    code = 0
    with _run_lock:
        old_out, old_err = sys.stdout, sys.stderr
        try:
            sys.stdout = out_stream
            sys.stderr = err_stream
            try:
                yt_dlp.main(args)
            except SystemExit as exc:
                c = exc.code
                code = int(c) if isinstance(c, int) else (0 if c is None else 1)
            except KeyboardInterrupt:
                code = 130
            except Exception as exc:
                err_stream.write(f"ERROR: {exc}\n")
                code = 1
        finally:
            out_stream.flush()
            err_stream.flush()
            sys.stdout = old_out
            sys.stderr = old_err
            _clear_cancel(call_id)
    return code
