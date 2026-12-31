"""Turning what members type and upload into something safe to show."""
import io
import re
import secrets
from pathlib import Path

from markupsafe import Markup, escape
from PIL import Image, ImageOps, UnidentifiedImageError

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


def save_photo(data: bytes, folder: Path) -> tuple[str, int, int]:
    """Checks that the upload is a real picture and stores a clean copy: turned the right way up, at most 2000 px,
    re-encoded as JPEG (so camera data such as GPS location is dropped, and nothing but a picture is ever served),
    plus a thumbnail. Returns (id, width, height)."""
    if len(data) > MAX_UPLOAD:
        raise PhotoError("A photo can be at most 8 MB.")
    try:
        with Image.open(io.BytesIO(data)) as probe:
            probe.verify()
        img = Image.open(io.BytesIO(data))
        if img.format not in ("JPEG", "PNG", "WEBP", "GIF", "HEIF", "MPO"):
            raise PhotoError("Use a JPEG, PNG, WebP or GIF photo.")
        img.load()
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError, SyntaxError) as e:
        raise PhotoError("That file is not a photo we can read.") from e
    img = ImageOps.exif_transpose(img)
    if img.mode in ("RGBA", "LA", "P"):
        img = img.convert("RGBA")
        bg = Image.new("RGB", img.size, (255, 255, 255))
        bg.paste(img, mask=img.getchannel("A"))
        img = bg
    else:
        img = img.convert("RGB")
    img.thumbnail((MAX_SIDE, MAX_SIDE), Image.LANCZOS)
    pid = secrets.token_hex(12)
    folder.mkdir(parents=True, exist_ok=True)
    img.save(folder / f"{pid}.jpg", "JPEG", quality=86, optimize=True, progressive=True)
    thumb = img.copy()
    thumb.thumbnail((THUMB_SIDE, THUMB_SIDE), Image.LANCZOS)
    thumb.save(folder / f"{pid}_t.jpg", "JPEG", quality=80, optimize=True)
    return pid, img.width, img.height


def delete_photo_files(folder: Path, pid: str) -> None:
    for name in (f"{pid}.jpg", f"{pid}_t.jpg"):
        (folder / name).unlink(missing_ok=True)
