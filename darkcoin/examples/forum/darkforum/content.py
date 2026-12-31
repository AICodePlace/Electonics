"""Turning what members type and upload into something safe to show."""
import io
import json
import re
import secrets
import shutil
import subprocess
from pathlib import Path
from typing import NamedTuple

from markupsafe import Markup, escape
from PIL import Image, ImageOps, ImageSequence, UnidentifiedImageError

try:                                    # iPhone HEIC photos, if the optional plugin is installed
    from pillow_heif import register_heif_opener
    register_heif_opener()
except ImportError:
    pass

MAX_UPLOAD = 8 * 1024 * 1024          # bytes per photo, as uploaded
MAX_SIDE, THUMB_SIDE = 2000, 480       # pixels, as stored
MAX_PIXELS = 50_000_000                # refuses "decompression bombs"
Image.MAX_IMAGE_PIXELS = MAX_PIXELS

_URL = re.compile(r"https?://[^\s<>\"']+[^\s<>\"'.,;:!?)\]]")


def render(text: str) -> Markup:
    """Plain text to HTML: everything escaped, paragraphs and line breaks kept, links clickable (and marked nofollow).
    A line starting with "> " is a quote."""
    out = []
    for para in re.split(r"\n\s*\n", text.strip()):
        lines = para.split("\n")
        if all(l.startswith(">") for l in lines):
            inner = "<br>".join(_links(l[1:].strip()) for l in lines)
            out.append(f"<blockquote>{inner}</blockquote>")
        else:
            out.append("<p>" + "<br>".join(_links(l) for l in lines) + "</p>")
    return Markup("".join(out))


def _links(line: str) -> str:
    parts, last = [], 0
    for m in _URL.finditer(line):
        parts.append(str(escape(line[last:m.start()])))
        url = escape(m.group(0))
        parts.append(f'<a href="{url}" rel="nofollow noopener noreferrer" target="_blank">{url}</a>')
        last = m.end()
    parts.append(str(escape(line[last:])))
    return "".join(parts)


class PhotoError(ValueError):
    pass


class Media(NamedTuple):
    id: str
    kind: str            # photo | gif | video | avatar
    width: int
    height: int
    duration: float = 0


# Files kept for each kind of media ("_t.jpg" is the small picture shown in grids, and a video's poster).
FILES = {"photo": (".jpg", "_t.jpg"), "gif": (".gif", "_t.jpg"), "video": (".mp4", "_t.jpg"), "avatar": (".jpg",)}
MAX_GIF_UPLOAD = 20 * 1024 * 1024
GIF_SIDE, MAX_GIF_FRAMES, MAX_GIF_PIXELS = 640, 400, 150_000_000   # pixels of all frames together


def _open(data: bytes) -> Image.Image:
    try:
        with Image.open(io.BytesIO(data)) as probe:
            probe.verify()
        img = Image.open(io.BytesIO(data))
        if img.format not in ("JPEG", "PNG", "WEBP", "GIF", "HEIF", "MPO"):
            raise PhotoError("Use a JPEG, PNG, WebP or GIF picture.")
        img.load()
        return img
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError, SyntaxError, EOFError) as e:
        raise PhotoError("That file is not a photo we can read.") from e


def _flat(img: Image.Image) -> Image.Image:
    """RGB, with any transparency put on white."""
    if img.mode in ("RGBA", "LA", "P", "PA"):
        img = img.convert("RGBA")
        bg = Image.new("RGB", img.size, (255, 255, 255))
        bg.paste(img, mask=img.getchannel("A"))
        return bg
    return img.convert("RGB")


def _thumb(img: Image.Image, path: Path) -> None:
    t = _flat(img)
    t.thumbnail((THUMB_SIDE, THUMB_SIDE), Image.LANCZOS)
    t.save(path, "JPEG", quality=80, optimize=True)


def save_photo(data: bytes, folder: Path) -> Media:
    """Checks that the upload is a real picture and stores a clean copy. A still picture is turned the right way up, made
    at most 2000 px and re-encoded as JPEG (camera data such as GPS location is dropped). An animated GIF, WebP or PNG
    stays animated: its frames are re-encoded as a new GIF of at most 640 px. Both get a thumbnail."""
    animated_limit = MAX_GIF_UPLOAD if data[:4] in (b"GIF8", b"RIFF") or data[:8] == b"\x89PNG\r\n\x1a\n" else MAX_UPLOAD
    if len(data) > animated_limit:
        raise PhotoError("A photo can be at most 8 MB (an animated GIF 20 MB).")
    img = _open(data)
    folder.mkdir(parents=True, exist_ok=True)
    pid = secrets.token_hex(12)
    if getattr(img, "is_animated", False) and getattr(img, "n_frames", 1) > 1:
        return _save_animation(img, folder, pid)
    if len(data) > MAX_UPLOAD:
        raise PhotoError("A photo can be at most 8 MB.")
    img = _flat(ImageOps.exif_transpose(img))
    img.thumbnail((MAX_SIDE, MAX_SIDE), Image.LANCZOS)
    img.save(folder / f"{pid}.jpg", "JPEG", quality=86, optimize=True, progressive=True)
    _thumb(img, folder / f"{pid}_t.jpg")
    return Media(pid, "photo", img.width, img.height)


def _save_animation(img: Image.Image, folder: Path, pid: str) -> Media:
    n = img.n_frames
    if n > MAX_GIF_FRAMES or img.width * img.height * n > MAX_GIF_PIXELS:
        raise PhotoError("That animation is too long or too large. Upload it as a video instead.")
    frames, durations = [], []
    try:
        for frame in ImageSequence.Iterator(img):
            f = frame.convert("RGBA")
            f.thumbnail((GIF_SIDE, GIF_SIDE), Image.LANCZOS)
            frames.append(f)
            durations.append(max(20, int(frame.info.get("duration") or 100)))
    except (OSError, EOFError, ValueError) as e:
        raise PhotoError("That animation could not be read.") from e
    path = folder / f"{pid}.gif"
    frames[0].save(path, "GIF", save_all=True, append_images=frames[1:], duration=durations, loop=0, disposal=2, optimize=False)
    if path.stat().st_size > 2 * MAX_GIF_UPLOAD:
        path.unlink()
        raise PhotoError("That animation is too large. Upload it as a video instead.")
    _thumb(frames[0], folder / f"{pid}_t.jpg")
    return Media(pid, "gif", frames[0].width, frames[0].height, sum(durations) / 1000)


def save_avatar(data: bytes, folder: Path) -> Media:
    """A profile picture: the middle square of the picture, 256 x 256, as a new JPEG."""
    if len(data) > MAX_UPLOAD:
        raise PhotoError("A picture can be at most 8 MB.")
    img = _flat(ImageOps.exif_transpose(_open(data)))
    img = ImageOps.fit(img, (256, 256), Image.LANCZOS)
    pid = secrets.token_hex(12)
    folder.mkdir(parents=True, exist_ok=True)
    img.save(folder / f"{pid}.jpg", "JPEG", quality=88, optimize=True)
    return Media(pid, "avatar", 256, 256)


# ---------------------------------------------------------------------------------------------------------------- video
FFMPEG, FFPROBE = shutil.which("ffmpeg"), shutil.which("ffprobe")
MAX_VIDEO = 150 * 1024 * 1024        # bytes, as uploaded
MAX_SECONDS = 300                     # 5 minutes
VIDEO_SIDE = 1280                     # pixels, as stored (720p)


IMAGE_BRANDS = {b"heic", b"heix", b"heim", b"heis", b"hevc", b"hevx", b"mif1", b"msf1", b"avif", b"avis"}


def is_video(head: bytes) -> bool:
    """By the first 16 bytes: an MP4/MOV (but not an iPhone HEIC photo, which uses the same box) or a WebM/MKV."""
    return (head[4:8] == b"ftyp" and head[8:12] not in IMAGE_BRANDS) or head[:4] == b"\x1a\x45\xdf\xa3"


def video_supported() -> bool:
    return bool(FFMPEG and FFPROBE)


def _run(cmd: list[str], timeout: int) -> str:
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired as e:
        raise PhotoError("That video took too long to process. Try a shorter one.") from e
    if r.returncode != 0:
        raise PhotoError("That video could not be read. Use an MP4, MOV or WebM video.")
    return r.stdout


def _probe(path: Path, demuxer: str) -> dict:
    out = _run([FFPROBE, "-v", "error", "-protocol_whitelist", "file", "-f", demuxer, "-print_format", "json",
                "-show_format", "-show_streams", str(path)], 60)
    try:
        return json.loads(out)
    except ValueError as e:
        raise PhotoError("That video could not be read.") from e


def save_video(src: Path, folder: Path) -> Media:
    """Checks that the upload is a real MP4, MOV or WebM video of at most 5 minutes and stores a clean MP4 (H.264/AAC,
    which every browser plays) without its metadata (camera, place), plus a poster picture. A phone video that is already
    H.264 is only re-packed (fast); anything else is converted to 720p."""
    if not video_supported():
        raise PhotoError("Videos can't be uploaded on this forum yet (the server needs ffmpeg).")
    size = src.stat().st_size
    if size > MAX_VIDEO:
        raise PhotoError(f"A video can be at most {MAX_VIDEO // 1024 // 1024} MB.")
    with open(src, "rb") as f:
        head = f.read(16)
    # Only these two container types are opened, and ffmpeg is told which one: nothing else in the file is trusted.
    if head[4:8] == b"ftyp":
        demuxer = "mov"
    elif head[:4] == b"\x1a\x45\xdf\xa3":
        demuxer = "matroska"
    else:
        raise PhotoError("Use an MP4, MOV or WebM video.")
    info = _probe(src, demuxer)
    streams = info.get("streams", [])
    v = next((x for x in streams if x.get("codec_type") == "video" and not x.get("disposition", {}).get("attached_pic")), None)
    a = next((x for x in streams if x.get("codec_type") == "audio"), None)
    try:
        duration = float(info.get("format", {}).get("duration") or (v or {}).get("duration") or 0)
    except ValueError:
        duration = 0
    if not v or duration <= 0:
        raise PhotoError("That file has no video we can play.")
    if duration > MAX_SECONDS + 0.5:
        raise PhotoError(f"A video can be at most {MAX_SECONDS // 60} minutes long.")
    w, h = int(v.get("width") or 0), int(v.get("height") or 0)
    if not (16 <= w <= 8192 and 16 <= h <= 8192):
        raise PhotoError("That video's size is not supported.")
    rotated = any(sd.get("rotation") for sd in v.get("side_data_list", [])) or v.get("tags", {}).get("rotate") not in (None, "0")
    copy = (demuxer == "mov" and v.get("codec_name") == "h264" and v.get("pix_fmt") in ("yuv420p", "yuvj420p")
            and max(w, h) <= 1920 and not rotated and (a is None or a.get("codec_name") == "aac"))
    folder.mkdir(parents=True, exist_ok=True)
    pid = secrets.token_hex(12)
    out, part, poster = folder / f"{pid}.mp4", folder / f"{pid}.part.mp4", folder / f"{pid}_t.jpg"
    cmd = [FFMPEG, "-v", "error", "-nostdin", "-y", "-protocol_whitelist", "file", "-f", demuxer, "-i", str(src),
           "-map", "0:v:0", "-map", "0:a:0?", "-map_metadata", "-1", "-map_chapters", "-1", "-sn", "-dn", "-t", str(MAX_SECONDS)]
    if copy:
        cmd += ["-c", "copy"]
    else:
        side = VIDEO_SIDE
        scale = (f"scale='if(gte(iw,ih),trunc(min({side},iw)/2)*2,-2)':'if(gte(iw,ih),-2,trunc(min({side},ih)/2)*2)'")
        cmd += ["-vf", scale, "-c:v", "libx264", "-preset", "veryfast", "-crf", "26", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "128k", "-ac", "2"]
    try:
        _run(cmd + ["-movflags", "+faststart", "-f", "mp4", str(part)], 900)
        final = _probe(part, "mov")
        fv = next(x for x in final["streams"] if x.get("codec_type") == "video")
        fdur = float(final["format"].get("duration") or duration)
        _run([FFMPEG, "-v", "error", "-nostdin", "-y", "-protocol_whitelist", "file", "-f", "mov", "-ss", str(min(1.0, fdur / 2)),
              "-i", str(part), "-frames:v", "1", "-vf", f"scale='min({THUMB_SIDE},iw)':-2", "-f", "image2", "-c:v", "mjpeg", str(poster)], 60)
        with Image.open(poster) as p:          # make sure the poster is a real picture, and re-save it cleanly
            _thumb(p, poster)
        part.rename(out)
    except (PhotoError, StopIteration, KeyError, ValueError, OSError) as e:
        for f in (part, out, poster):
            f.unlink(missing_ok=True)
        if isinstance(e, PhotoError):
            raise
        raise PhotoError("That video could not be converted.") from e
    fw, fh = int(fv.get("width") or w), int(fv.get("height") or h)
    return Media(pid, "video", fw, fh, round(fdur, 1))


def delete_photo_files(folder: Path, pid: str) -> None:
    for ext in (".jpg", "_t.jpg", ".gif", ".mp4", ".part.mp4"):
        (folder / f"{pid}{ext}").unlink(missing_ok=True)
