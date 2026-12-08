#!/usr/bin/env python3
"""
FastMedia — a fast local photo / video / GIF viewer for Linux (Ubuntu).

Left:  folder tree + quick places.
Right: a grid of large thumbnails for the selected folder.
Click a thumbnail to open the built-in viewer/player, with Previous / Next
along the bottom. Photos and GIFs show instantly; videos play with a scrubber.

Thumbnails are generated in the background and cached on disk, so a folder is
quick the first time and instant afterwards.
"""

import os
import sys
import hashlib
import shutil
import subprocess
import tempfile
from pathlib import Path

from PySide6.QtCore import (
    Qt, QSize, QDir, QThreadPool, QRunnable, QObject, Signal, Slot, QTimer,
    QPointF, QUrl, QPoint,
)
from PySide6.QtGui import (
    QImage, QImageReader, QPixmap, QIcon, QMovie, QPainter, QColor, QPolygonF,
    QKeySequence, QShortcut, QAction, QFont,
)
from PySide6.QtWidgets import (
    QApplication, QMainWindow, QSplitter, QTreeView, QListWidget, QListWidgetItem,
    QFileSystemModel, QWidget, QVBoxLayout, QHBoxLayout, QLabel, QPushButton,
    QSlider, QStyle, QStackedWidget, QAbstractItemView, QListView, QToolBar,
    QFileDialog, QSizePolicy, QFrame,
)
from PySide6.QtMultimedia import QMediaPlayer, QAudioOutput
from PySide6.QtMultimediaWidgets import QVideoWidget

# ---------------------------------------------------------------- file types
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".bmp", ".webp", ".tiff", ".tif",
             ".ppm", ".pgm", ".xpm", ".ico", ".jfif", ".avif"}
GIF_EXT = {".gif"}
VIDEO_EXT = {".mp4", ".mkv", ".mov", ".avi", ".webm", ".m4v", ".wmv", ".flv",
             ".mpg", ".mpeg", ".3gp", ".ts", ".m2ts", ".ogv"}
MEDIA_EXT = IMAGE_EXT | GIF_EXT | VIDEO_EXT

FFMPEG = shutil.which("ffmpeg")

CACHE_DIR = Path(os.environ.get("XDG_CACHE_HOME", str(Path.home() / ".cache"))) / "fastmedia" / "thumbs"
CACHE_DIR.mkdir(parents=True, exist_ok=True)


def kind_of(path):
    ext = Path(path).suffix.lower()
    if ext in VIDEO_EXT:
        return "video"
    if ext in GIF_EXT:
        return "gif"
    if ext in IMAGE_EXT:
        return "image"
    return "other"


# ---------------------------------------------------------------- thumbnails
def _cache_file(path, box):
    try:
        st = os.stat(path)
        raw = f"{os.path.abspath(path)}|{st.st_mtime_ns}|{st.st_size}|{box}"
    except OSError:
        raw = f"{os.path.abspath(path)}|{box}"
    return CACHE_DIR / (hashlib.sha1(raw.encode("utf-8")).hexdigest() + ".png")


def _overlay_play(img, box):
    img = img.convertToFormat(QImage.Format_ARGB32)
    p = QPainter(img)
    p.setRenderHint(QPainter.Antialiasing)
    w, h = img.width(), img.height()
    r = min(w, h) * 0.17
    cx, cy = w / 2.0, h / 2.0
    p.setPen(Qt.NoPen)
    p.setBrush(QColor(0, 0, 0, 120))
    p.drawEllipse(QPointF(cx, cy), r, r)
    tri = QPolygonF([
        QPointF(cx - r * 0.35, cy - r * 0.52),
        QPointF(cx - r * 0.35, cy + r * 0.52),
        QPointF(cx + r * 0.6, cy),
    ])
    p.setBrush(QColor(255, 255, 255, 235))
    p.drawPolygon(tri)
    p.end()
    return img


def _fit(img, box):
    if img.width() > box or img.height() > box:
        return img.scaled(box, box, Qt.KeepAspectRatio, Qt.SmoothTransformation)
    return img


def _image_thumb(path, box):
    reader = QImageReader(path)
    reader.setAutoTransform(True)
    size = reader.size()
    if size.isValid() and not size.isEmpty():
        reader.setScaledSize(size.scaled(box, box, Qt.KeepAspectRatio))
    img = reader.read()
    if img.isNull():
        return None
    return _fit(img, box)


def _video_thumb(path, box):
    if not FFMPEG:
        return None
    fd, tmp = tempfile.mkstemp(suffix=".png", dir=str(CACHE_DIR))
    os.close(fd)
    try:
        ok = False
        for ss in ("1", "0"):
            cmd = [FFMPEG, "-nostdin", "-y", "-ss", ss, "-i", path,
                   "-frames:v", "1", "-vf", f"scale='min({box},iw)':-2",
                   "-f", "image2", tmp]
            try:
                r = subprocess.run(cmd, stdout=subprocess.DEVNULL,
                                   stderr=subprocess.DEVNULL, timeout=25)
            except (subprocess.TimeoutExpired, OSError):
                continue
            if r.returncode == 0 and os.path.exists(tmp) and os.path.getsize(tmp) > 0:
                ok = True
                break
        if not ok:
            return None
        img = QImage(tmp)
        if img.isNull():
            return None
        return _overlay_play(_fit(img, box), box)
    finally:
        try:
            os.remove(tmp)
        except OSError:
            pass


def _placeholder_thumb(path, box):
    img = QImage(box, box, QImage.Format_ARGB32)
    img.fill(QColor(42, 50, 66))
    p = QPainter(img)
    p.setRenderHint(QPainter.Antialiasing)
    ext = (Path(path).suffix.lower().lstrip(".") or "?").upper()
    f = QFont()
    f.setBold(True)
    f.setPointSize(max(9, box // 13))
    p.setFont(f)
    p.setPen(QColor(150, 162, 184))
    p.drawText(img.rect(), Qt.AlignCenter, ext)
    p.end()
    if kind_of(path) == "video":
        img = _overlay_play(img, box)
    return img


def make_thumb(path, box):
    """Return a QImage thumbnail (<= box px), using a disk cache."""
    cp = _cache_file(path, box)
    if cp.exists():
        img = QImage(str(cp))
        if not img.isNull():
            return img
    k = kind_of(path)
    img = _video_thumb(path, box) if k == "video" else _image_thumb(path, box)
    if img is None or img.isNull():
        img = _placeholder_thumb(path, box)
    try:
        img.save(str(cp), "PNG")
    except Exception:
        pass
    return img


class _ThumbSignals(QObject):
    done = Signal(str, int, QImage)  # path, generation, image


class _ThumbTask(QRunnable):
    def __init__(self, path, gen, box, signals):
        super().__init__()
        self.path, self.gen, self.box, self.signals = path, gen, box, signals

    def run(self):
        try:
            img = make_thumb(self.path, self.box)
        except Exception:
            img = QImage()
        self.signals.done.emit(self.path, self.gen, img if img is not None else QImage())


# ---------------------------------------------------------------- viewer bits
class ImageView(QLabel):
    """Shows a still image scaled to fit while keeping its aspect ratio."""
    def __init__(self):
        super().__init__()
        self.setAlignment(Qt.AlignCenter)
        self.setMinimumSize(1, 1)
        self.setStyleSheet("background:#07090e;")
        self._pix = None

    def show_image(self, path):
        self._pix = QPixmap(path)
        self._rescale()

    def clear_media(self):
        self._pix = None
        self.clear()

    def resizeEvent(self, e):
        self._rescale()
        super().resizeEvent(e)

    def _rescale(self):
        if self._pix and not self._pix.isNull():
            self.setPixmap(self._pix.scaled(self.size(), Qt.KeepAspectRatio,
                                            Qt.SmoothTransformation))


class GifView(QLabel):
    """Plays an animated GIF scaled to fit the available area."""
    def __init__(self):
        super().__init__()
        self.setAlignment(Qt.AlignCenter)
        self.setMinimumSize(1, 1)
        self.setStyleSheet("background:#07090e;")
        self._movie = None
        self._native = QSize()

    def show_gif(self, path):
        self.clear_media()
        self._movie = QMovie(path)
        self._movie.setCacheMode(QMovie.CacheAll)
        self._movie.jumpToFrame(0)
        self._native = self._movie.currentImage().size()
        self.setMovie(self._movie)
        self._rescale()
        self._movie.start()

    def clear_media(self):
        if self._movie:
            self._movie.stop()
            self._movie = None
        self.clear()

    def resizeEvent(self, e):
        self._rescale()
        super().resizeEvent(e)

    def _rescale(self):
        if self._movie and self._native.isValid() and not self._native.isEmpty():
            self._movie.setScaledSize(self._native.scaled(self.size(), Qt.KeepAspectRatio))


def _fmt_time(ms):
    if ms is None or ms < 0:
        ms = 0
    s = ms // 1000
    h, s = divmod(s, 3600)
    m, s = divmod(s, 60)
    return (f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}")


class _FilmThumb(QFrame):
    """One clickable thumbnail in the viewer's bottom filmstrip."""
    clicked_index = Signal(int)
    W, H = 118, 80

    def __init__(self, index, name):
        super().__init__()
        self.index = index
        self.setObjectName("fthumb")
        self.setFixedSize(self.W, self.H)
        self.setToolTip(name)
        self.setCursor(Qt.PointingHandCursor)
        self._cur = False
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        self._lbl = QLabel()
        self._lbl.setAlignment(Qt.AlignCenter)
        lay.addWidget(self._lbl)
        self._apply_style()

    def set_image(self, img):
        if img and not img.isNull():
            pm = QPixmap.fromImage(img).scaled(
                QSize(self.W - 4, self.H - 4), Qt.KeepAspectRatio,
                Qt.SmoothTransformation)
            self._lbl.setPixmap(pm)

    def set_current(self, on):
        self._cur = on
        self._apply_style()

    def _apply_style(self):
        if self._cur:
            self.setStyleSheet(
                "#fthumb{border:2px solid #6c8cff; border-radius:9px; background:#16213c;}")
        else:
            self.setStyleSheet(
                "#fthumb{border:1px solid #1f2a3d; border-radius:9px; background:#0b0f18;}"
                "#fthumb:hover{border:1px solid #3c5277; background:#121a28;}")

    def mousePressEvent(self, e):
        self.clicked_index.emit(self.index)
        super().mousePressEvent(e)


class Viewer(QWidget):
    """Full-window viewer: image / gif / video, with Prev / Next and video controls."""
    closed = Signal()

    def __init__(self):
        super().__init__()
        self.files = []
        self.index = -1
        self._pool = QThreadPool.globalInstance()
        self._film_box = 160
        self._film_signals = _ThumbSignals()
        self._film_signals.done.connect(self._on_film_thumb)
        self._film_slots = {}
        self._film_gen = 0

        root = QVBoxLayout(self)
        root.setContentsMargins(0, 0, 0, 0)
        root.setSpacing(0)

        # top bar: title + counter badge + close
        topbar = QWidget()
        topbar.setObjectName("topBar")
        top = QHBoxLayout(topbar)
        top.setContentsMargins(16, 10, 16, 10)
        self.title = QLabel("")
        self.title.setObjectName("viewerTitle")
        self.counter = QLabel("")
        self.counter.setObjectName("badge")
        close = QPushButton("✕  Close")
        close.setObjectName("close")
        close.setCursor(Qt.PointingHandCursor)
        close.clicked.connect(self.close_viewer)
        top.addWidget(self.title, 1)
        top.addWidget(self.counter)
        top.addSpacing(12)
        top.addWidget(close)
        root.addWidget(topbar)

        # center: stacked image / gif / video
        self.image = ImageView()
        self.gif = GifView()
        self.video = QVideoWidget()
        self.video.setStyleSheet("background:#07090e;")
        self.stack = QStackedWidget()
        self.stack.addWidget(self.image)   # 0
        self.stack.addWidget(self.gif)     # 1
        self.stack.addWidget(self.video)   # 2
        root.addWidget(self.stack, 1)

        self.player = QMediaPlayer()
        self.audio = QAudioOutput()
        self.player.setAudioOutput(self.audio)
        self.player.setVideoOutput(self.video)
        self.player.positionChanged.connect(self._on_pos)
        self.player.durationChanged.connect(self._on_dur)
        self.player.playbackStateChanged.connect(self._on_state)

        # video controls row
        self.ctl = QWidget()
        self.ctl.setObjectName("ctlBar")
        c = QHBoxLayout(self.ctl)
        c.setContentsMargins(16, 8, 16, 8)
        c.setSpacing(12)
        self.playpause = QPushButton()
        self.playpause.setObjectName("iconBtn")
        self.playpause.setCursor(Qt.PointingHandCursor)
        self.playpause.clicked.connect(self.toggle_play)
        self.pos = QSlider(Qt.Horizontal)
        self.pos.setRange(0, 0)
        self.pos.setCursor(Qt.PointingHandCursor)
        self.pos.sliderMoved.connect(self.player.setPosition)
        self.time = QLabel("0:00 / 0:00")
        self.time.setObjectName("timeLbl")
        self.time.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
        c.addWidget(self.playpause)
        c.addWidget(self.pos, 1)
        c.addWidget(self.time)
        root.addWidget(self.ctl)

        # filmstrip: up to 5 previous + current + 5 next, click to jump
        self.strip = QWidget()
        self.strip.setObjectName("strip")
        self._strip_lay = QHBoxLayout(self.strip)
        self._strip_lay.setContentsMargins(14, 10, 14, 10)
        self._strip_lay.setSpacing(8)
        root.addWidget(self.strip)

        # bottom: Previous / Next
        bottombar = QWidget()
        bottombar.setObjectName("bottomBar")
        nav = QHBoxLayout(bottombar)
        nav.setContentsMargins(16, 10, 16, 14)
        self.prev = QPushButton("←   Previous")
        self.prev.setObjectName("nav")
        self.next = QPushButton("Next   →")
        self.next.setObjectName("nav")
        self.prev.setCursor(Qt.PointingHandCursor)
        self.next.setCursor(Qt.PointingHandCursor)
        self.prev.clicked.connect(self.show_prev)
        self.next.clicked.connect(self.show_next)
        self.name = QLabel("")
        self.name.setObjectName("viewerName")
        self.name.setAlignment(Qt.AlignCenter)
        nav.addWidget(self.prev)
        nav.addWidget(self.name, 1)
        nav.addWidget(self.next)
        root.addWidget(bottombar)

        self._style_play()

    # ---- playlist
    def open(self, files, index):
        self.files = files
        self.index = index
        self._load()

    def _load(self):
        self._stop_all()
        if not (0 <= self.index < len(self.files)):
            return
        path = self.files[self.index]
        k = kind_of(path)
        self.title.setText(Path(path).name)
        self.name.setText(Path(path).name)
        self.counter.setText(f"{self.index + 1} of {len(self.files)}")
        self.prev.setEnabled(self.index > 0)
        self.next.setEnabled(self.index < len(self.files) - 1)
        is_video = (k == "video")
        self.ctl.setVisible(is_video)
        if k == "image":
            self.stack.setCurrentWidget(self.image)
            self.image.show_image(path)
        elif k == "gif":
            self.stack.setCurrentWidget(self.gif)
            self.gif.show_gif(path)
        elif k == "video":
            self.stack.setCurrentWidget(self.video)
            self.player.setSource(QUrl.fromLocalFile(path))
            self.player.play()
        else:
            self.stack.setCurrentWidget(self.image)
            self.image.clear_media()
        self._build_strip()

    # ---- filmstrip
    def _build_strip(self):
        # clear previous slots
        while self._strip_lay.count():
            it = self._strip_lay.takeAt(0)
            w = it.widget()
            if w:
                w.deleteLater()
        self._film_slots = {}
        self._film_gen += 1
        gen = self._film_gen
        n = len(self.files)
        if n <= 1:
            self.strip.setVisible(False)
            return
        self.strip.setVisible(True)
        window = 5  # how many files to show on each side
        start = max(0, self.index - window)
        end = min(n - 1, self.index + window)
        self._strip_lay.addStretch(1)
        for i in range(start, end + 1):
            path = self.files[i]
            t = _FilmThumb(i, Path(path).name)
            t.clicked_index.connect(self.jump_to)
            if i == self.index:
                t.set_current(True)
            self._strip_lay.addWidget(t)
            self._film_slots.setdefault(path, []).append(t)
            self._pool.start(_ThumbTask(path, gen, self._film_box, self._film_signals))
        self._strip_lay.addStretch(1)

    @Slot(str, int, QImage)
    def _on_film_thumb(self, path, gen, img):
        if gen != self._film_gen:
            return
        for t in self._film_slots.get(path, []):
            t.set_image(img)

    def jump_to(self, i):
        if 0 <= i < len(self.files) and i != self.index:
            self.index = i
            self._load()

    def _stop_all(self):
        self.player.stop()
        self.player.setSource(QUrl())
        self.gif.clear_media()
        self.image.clear_media()

    def show_prev(self):
        if self.index > 0:
            self.index -= 1
            self._load()

    def show_next(self):
        if self.index < len(self.files) - 1:
            self.index += 1
            self._load()

    def close_viewer(self):
        self._stop_all()
        self.closed.emit()

    # ---- video controls
    def toggle_play(self):
        if self.player.playbackState() == QMediaPlayer.PlayingState:
            self.player.pause()
        else:
            self.player.play()

    def _style_play(self):
        playing = self.player.playbackState() == QMediaPlayer.PlayingState
        icon = self.style().standardIcon(
            QStyle.SP_MediaPause if playing else QStyle.SP_MediaPlay)
        self.playpause.setIcon(icon)

    @Slot()
    def _on_state(self, *a):
        self._style_play()

    @Slot(int)
    def _on_pos(self, ms):
        if not self.pos.isSliderDown():
            self.pos.setValue(ms)
        self.time.setText(f"{_fmt_time(ms)} / {_fmt_time(self.player.duration())}")

    @Slot(int)
    def _on_dur(self, ms):
        self.pos.setRange(0, ms)
        self.time.setText(f"{_fmt_time(self.player.position())} / {_fmt_time(ms)}")


# ---------------------------------------------------------------- main window
PLACES = [
    ("Home", Path.home()),
    ("Desktop", Path.home() / "Desktop"),
    ("Documents", Path.home() / "Documents"),
    ("Downloads", Path.home() / "Downloads"),
    ("Pictures", Path.home() / "Pictures"),
    ("Videos", Path.home() / "Videos"),
]


class FastMedia(QMainWindow):
    def __init__(self, start_path=None):
        super().__init__()
        self._start_path = start_path
        self.setWindowTitle("FastMedia")
        self.resize(1280, 820)
        self._box = 200
        self._gen = 0
        self._items = {}        # path -> QListWidgetItem
        self._requested = set()
        self._files = []
        self._pool = QThreadPool.globalInstance()
        self._pool.setMaxThreadCount(max(2, os.cpu_count() or 2))
        self._signals = _ThumbSignals()
        self._signals.done.connect(self._on_thumb)

        self._type_icons = {k: QIcon(QPixmap.fromImage(_placeholder_thumb("x." + e, 96)))
                            for k, e in (("image", "jpg"), ("gif", "gif"),
                                         ("video", "mp4"), ("other", "bin"))}

        self._build_toolbar()

        # ---- browser page: places + tree | thumbnail grid
        self.fsmodel = QFileSystemModel()
        self.fsmodel.setRootPath("/")
        self.fsmodel.setFilter(QDir.NoDotAndDotDot | QDir.AllDirs)
        self.tree = QTreeView()
        self.tree.setModel(self.fsmodel)
        self.tree.setRootIndex(self.fsmodel.index("/"))
        for col in range(1, self.fsmodel.columnCount()):
            self.tree.hideColumn(col)
        self.tree.setHeaderHidden(True)
        self.tree.selectionModel().currentChanged.connect(self._on_tree)

        self.places = QListWidget()
        self.places.setObjectName("places")
        self.places.setIconSize(QSize(18, 18))
        self.places.setMaximumHeight(len(PLACES) * 38 + 10)
        self.places.setCursor(Qt.PointingHandCursor)
        for name, p in PLACES:
            if p.exists():
                it = QListWidgetItem(self.style().standardIcon(QStyle.SP_DirIcon), name)
                it.setData(Qt.UserRole, str(p))
                self.places.addItem(it)
        self.places.itemClicked.connect(
            lambda it: self.go_to(it.data(Qt.UserRole)))

        left = QWidget()
        lv = QVBoxLayout(left)
        lv.setContentsMargins(8, 8, 4, 8)
        lv.setSpacing(4)
        lab = QLabel("PLACES")
        lab.setObjectName("section")
        lv.addWidget(lab)
        lv.addWidget(self.places)
        lab2 = QLabel("FOLDERS")
        lab2.setObjectName("section")
        lv.addWidget(lab2)
        lv.addWidget(self.tree, 1)

        self.grid = QListWidget()
        self.grid.setObjectName("grid")
        self.grid.setViewMode(QListView.IconMode)
        self.grid.setResizeMode(QListView.Adjust)
        self.grid.setMovement(QListView.Static)
        self.grid.setUniformItemSizes(True)
        self.grid.setWordWrap(True)
        self.grid.setSpacing(10)
        self.grid.setSelectionMode(QAbstractItemView.SingleSelection)
        self.grid.setVerticalScrollMode(QAbstractItemView.ScrollPerPixel)
        self._apply_box()
        self.grid.itemClicked.connect(self._open_item)
        self.grid.itemActivated.connect(self._open_item)
        self.grid.verticalScrollBar().valueChanged.connect(self._schedule_visible)

        split = QSplitter()
        split.setObjectName("split")
        split.setHandleWidth(10)
        split.addWidget(left)
        split.addWidget(self.grid)
        split.setStretchFactor(0, 0)
        split.setStretchFactor(1, 1)
        split.setSizes([300, 980])

        browser = QWidget()
        bl = QVBoxLayout(browser)
        bl.setContentsMargins(10, 10, 10, 10)
        bl.addWidget(split)

        # ---- viewer page
        self.viewer = Viewer()
        self.viewer.closed.connect(self._close_viewer)

        self.pages = QStackedWidget()
        self.pages.addWidget(browser)      # 0 browser
        self.pages.addWidget(self.viewer)  # 1 viewer
        self.setCentralWidget(self.pages)

        self._status = self.statusBar()
        self._visible_timer = QTimer(self)
        self._visible_timer.setSingleShot(True)
        self._visible_timer.setInterval(40)
        self._visible_timer.timeout.connect(self._request_visible)

        self._install_shortcuts()

        # open a sensible default folder (or a path/file given on the command line)
        start = None
        if self._start_path:
            p = Path(self._start_path).expanduser()
            if p.is_file():
                p = p.parent
            if p.is_dir():
                start = p
        if start is None:
            start = Path.home() / "Pictures"
            if not start.exists():
                start = Path.home()
        self.go_to(str(start))

    # ---- toolbar
    def _build_toolbar(self):
        tb = QToolBar()
        tb.setObjectName("toolbar")
        tb.setMovable(False)
        self.addToolBar(tb)

        title = QLabel('<span style="color:#7aa2ff;">✦</span>&nbsp; FastMedia')
        title.setObjectName("appTitle")
        tb.addWidget(title)

        tb.addWidget(self._spacer(16))
        openf = QPushButton("  Open folder…")
        openf.setObjectName("toolBtn")
        openf.setIcon(self.style().standardIcon(QStyle.SP_DirOpenIcon))
        openf.setCursor(Qt.PointingHandCursor)
        openf.clicked.connect(self._pick_folder)
        tb.addWidget(openf)

        spacer = QWidget()
        spacer.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Preferred)
        tb.addWidget(spacer)

        szlbl = QLabel("Thumbnail size")
        szlbl.setObjectName("toolLbl")
        tb.addWidget(szlbl)
        self.size_slider = QSlider(Qt.Horizontal)
        self.size_slider.setRange(120, 360)
        self.size_slider.setValue(self._box)
        self.size_slider.setFixedWidth(180)
        self.size_slider.setCursor(Qt.PointingHandCursor)
        self.size_slider.valueChanged.connect(self._size_preview)
        self.size_slider.sliderReleased.connect(self._size_commit)
        tb.addWidget(self._spacer(10))
        tb.addWidget(self.size_slider)
        self._size_label = QLabel(f"{self._box}px")
        self._size_label.setObjectName("sizeVal")
        tb.addWidget(self._spacer(8))
        tb.addWidget(self._size_label)
        tb.addWidget(self._spacer(6))

    @staticmethod
    def _spacer(w):
        s = QWidget()
        s.setFixedWidth(w)
        return s

    def _apply_box(self):
        b = self._box
        self.grid.setIconSize(QSize(b, b))
        self.grid.setGridSize(QSize(b + 26, b + 52))

    def _size_preview(self, v):
        self._size_label.setText(f" {v}px ")

    def _size_commit(self):
        self._box = self.size_slider.value()
        self._apply_box()
        if self._cur_dir:
            self.load_dir(self._cur_dir)

    def _pick_folder(self):
        d = QFileDialog.getExistingDirectory(self, "Open folder", str(Path.home()))
        if d:
            self.go_to(d)

    # ---- navigation between folders
    _cur_dir = None

    def go_to(self, path):
        path = str(path)
        idx = self.fsmodel.index(path)
        if idx.isValid():
            self.tree.setCurrentIndex(idx)
            self.tree.scrollTo(idx)
            self.tree.expand(idx)
        self.load_dir(path)

    def _on_tree(self, cur, _prev):
        if cur.isValid():
            self.load_dir(self.fsmodel.filePath(cur))

    def _on_places(self, item):
        self.go_to(item.data(Qt.UserRole))

    # ---- load a folder's media into the grid
    def load_dir(self, path):
        self._cur_dir = path
        self._gen += 1
        self._items.clear()
        self._requested.clear()
        self.grid.clear()
        try:
            entries = sorted(os.scandir(path), key=lambda e: e.name.lower())
        except OSError:
            self._status.showMessage(f"Can’t open {path}")
            return
        files = []
        for e in entries:
            try:
                if e.is_file() and Path(e.name).suffix.lower() in MEDIA_EXT:
                    files.append(e.path)
            except OSError:
                continue
        self._files = files
        for p in files:
            it = QListWidgetItem(self._type_icons.get(kind_of(p), self._type_icons["other"]),
                                 Path(p).name)
            it.setData(Qt.UserRole, p)
            it.setToolTip(Path(p).name)
            it.setSizeHint(QSize(self._box + 26, self._box + 52))
            self.grid.addItem(it)
            self._items[p] = it
        n = len(files)
        self._status.showMessage(
            f"{path}  —  {n} item{'s' if n != 1 else ''}"
            + ("" if FFMPEG else "   (install ffmpeg for video thumbnails)"))
        QTimer.singleShot(0, self._request_visible)
        # background prebuild of the whole folder (visible first)
        QTimer.singleShot(350, self._prebuild_all)

    def _schedule_visible(self, *_):
        self._visible_timer.start()

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._schedule_visible()

    def _enqueue(self, path):
        if path in self._requested:
            return
        self._requested.add(path)
        self._pool.start(_ThumbTask(path, self._gen, self._box, self._signals))

    def _request_visible(self):
        vp = self.grid.viewport().rect()
        margin = self._box + 60
        vp = vp.adjusted(0, -margin, 0, margin)
        for path, item in self._items.items():
            if path in self._requested:
                continue
            r = self.grid.visualItemRect(item)
            if r.isValid() and r.intersects(vp):
                self._enqueue(path)

    def _prebuild_all(self):
        gen = self._gen
        for path in list(self._items.keys()):
            if gen != self._gen:
                return
            self._enqueue(path)

    @Slot(str, int, QImage)
    def _on_thumb(self, path, gen, img):
        if gen != self._gen or img.isNull():
            return
        item = self._items.get(path)
        if item is not None:
            item.setIcon(QIcon(QPixmap.fromImage(img)))

    # ---- open / close the viewer
    def _open_item(self, item):
        path = item.data(Qt.UserRole)
        try:
            idx = self._files.index(path)
        except ValueError:
            return
        self.viewer.open(self._files, idx)
        self.pages.setCurrentWidget(self.viewer)

    def _close_viewer(self):
        self.pages.setCurrentIndex(0)
        self.grid.setFocus()

    # ---- keyboard
    def _install_shortcuts(self):
        def sc(keys, fn):
            s = QShortcut(QKeySequence(keys), self)
            s.activated.connect(fn)
            return s
        sc(Qt.Key_Left, self._k_prev)
        sc(Qt.Key_Right, self._k_next)
        sc(Qt.Key_Space, self._k_space)
        sc(Qt.Key_Escape, self._k_esc)
        sc(Qt.Key_F, self._k_fs)
        sc("F11", self._k_fs)

    def _in_viewer(self):
        return self.pages.currentWidget() is self.viewer

    def _k_prev(self):
        if self._in_viewer():
            self.viewer.show_prev()

    def _k_next(self):
        if self._in_viewer():
            self.viewer.show_next()

    def _k_space(self):
        if self._in_viewer() and self.viewer.ctl.isVisible():
            self.viewer.toggle_play()

    def _k_esc(self):
        if self._in_viewer():
            self.viewer.close_viewer()
        elif self.isFullScreen():
            self.showNormal()

    def _k_fs(self):
        self.showNormal() if self.isFullScreen() else self.showFullScreen()


DARK_QSS = """
* { font-family: "Inter", "Ubuntu", "Segoe UI", "Noto Sans", sans-serif; }
QMainWindow, QWidget { background:#0d1016; color:#e9eef6; font-size:13px; }

/* ---- top toolbar ---- */
QToolBar#toolbar {
    border:0; padding:8px 12px; spacing:8px;
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #1a2130, stop:1 #141a26);
    border-bottom:1px solid #222b3b;
}
QLabel#appTitle { color:#f2f5fb; font-size:15px; font-weight:700; letter-spacing:0.5px; padding-right:6px; }
QLabel#appTitle #dot { color:#7aa2ff; }
QLabel#toolLbl { color:#8793a9; font-weight:600; padding-left:4px; }
QLabel#sizeVal { color:#aeb9cc; font-weight:600; min-width:46px; }

QPushButton#toolBtn {
    background:#223049; border:1px solid #2e3f5d; border-radius:9px;
    padding:7px 14px; color:#e9f0fb; font-weight:600;
}
QPushButton#toolBtn:hover { background:#2a3a58; border-color:#3a4f76; }
QPushButton#toolBtn:pressed { background:#1f2c44; }

/* ---- status bar ---- */
QStatusBar { background:#10151f; color:#7f8ba0; border-top:1px solid #1d2635; }
QStatusBar::item { border:0; }

/* ---- left panel: places + folders ---- */
QLabel#section {
    color:#6d7a90; font-weight:700; font-size:11px; letter-spacing:1.4px;
    padding:8px 6px 4px 8px;
}
QTreeView, QListWidget {
    background:#10151f; border:1px solid #1e2736; border-radius:12px;
    padding:4px; outline:0;
}
QTreeView { padding:6px 4px; }
QTreeView::item, QListWidget#places::item {
    padding:6px 8px; border-radius:8px; color:#c3cddc;
}
QTreeView::item:hover, QListWidget#places::item:hover { background:#17202e; }
QTreeView::item:selected, QListWidget#places::item:selected {
    background: qlineargradient(x1:0,y1:0,x2:1,y2:0, stop:0 #2d4a7e, stop:1 #243a63);
    color:#ffffff;
}
QTreeView::branch { background:transparent; }

/* ---- thumbnail grid ---- */
QListWidget#grid { background:#0b0f17; border:1px solid #1b2433; border-radius:14px; padding:8px; }
QListWidget#grid::item {
    padding:6px; border-radius:12px; color:#aab6c8; margin:2px;
}
QListWidget#grid::item:hover { background:#141c29; }
QListWidget#grid::item:selected {
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #223a66, stop:1 #1b2e52);
    color:#ffffff; border:1px solid #3f66b5;
}

/* ---- buttons ---- */
QPushButton {
    background:#1e293c; border:1px solid #2a3851; border-radius:10px;
    padding:8px 16px; color:#e6edf8; font-weight:600;
}
QPushButton:hover { background:#263349; border-color:#36486a; }
QPushButton:pressed { background:#1a2335; }
QPushButton:disabled { color:#4e5a69; background:#141b28; border-color:#1d2635; }

QPushButton#nav {
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #3f6bd6, stop:1 #3159c0);
    border:1px solid #4f7ae6; color:#ffffff; padding:9px 20px; border-radius:11px;
}
QPushButton#nav:hover { background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #4a79e8, stop:1 #3a64cf); }
QPushButton#nav:pressed { background:#2d51ad; }
QPushButton#nav:disabled {
    background:#19202e; border-color:#232d3f; color:#44506a;
}
QPushButton#close {
    background:#1a2231; border:1px solid #2a3449; border-radius:10px; padding:8px 14px; color:#c7d2e2;
}
QPushButton#close:hover { background:#3a2230; border-color:#6e3347; color:#ffd9e2; }

QPushButton#iconBtn {
    background:#223049; border:1px solid #2f4061; border-radius:22px;
    min-width:44px; min-height:44px; padding:0;
}
QPushButton#iconBtn:hover { background:#2b3b5a; }

/* ---- viewer chrome ---- */
QWidget#topBar {
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #141a26, stop:1 #0f141e);
    border-bottom:1px solid #1d2635;
}
QWidget#bottomBar, QWidget#ctlBar {
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #0f141e, stop:1 #141a26);
    border-top:1px solid #1d2635;
}
QWidget#strip { background:#0a0e15; border-top:1px solid #161e2b; }
QLabel#viewerTitle { color:#f1f5fb; font-weight:700; font-size:14px; }
QLabel#viewerName { color:#9aa6ba; font-weight:600; }
QLabel#timeLbl { color:#8f9bb0; font-weight:600; min-width:96px; }
QLabel#badge {
    color:#aec3ea; background:#1a2740; border:1px solid #2a3c5e;
    border-radius:11px; padding:3px 12px; font-weight:700; font-size:12px;
}

/* ---- sliders ---- */
QSlider::groove:horizontal { height:6px; background:#222c40; border-radius:3px; }
QSlider::handle:horizontal {
    width:16px; height:16px; margin:-6px 0; border-radius:8px;
    background: qlineargradient(x1:0,y1:0,x2:0,y2:1, stop:0 #8fb0ff, stop:1 #5a86ef);
    border:1px solid #6f97ff;
}
QSlider::handle:horizontal:hover { background:#9cbaff; }
QSlider::sub-page:horizontal {
    background: qlineargradient(x1:0,y1:0,x2:1,y2:0, stop:0 #3f6bd6, stop:1 #5a86ef);
    border-radius:3px;
}

/* ---- scrollbars ---- */
QScrollBar:vertical { background:transparent; width:12px; margin:4px 2px; }
QScrollBar::handle:vertical { background:#2a3851; border-radius:5px; min-height:40px; }
QScrollBar::handle:vertical:hover { background:#38496a; }
QScrollBar:horizontal { background:transparent; height:12px; margin:2px 4px; }
QScrollBar::handle:horizontal { background:#2a3851; border-radius:5px; min-width:40px; }
QScrollBar::handle:horizontal:hover { background:#38496a; }
QScrollBar::add-line, QScrollBar::sub-line { width:0; height:0; }
QScrollBar::add-page, QScrollBar::sub-page { background:transparent; }

QLabel { color:#e9eef6; }
QToolTip { background:#1a2231; color:#e9eef6; border:1px solid #2a3449; border-radius:6px; padding:4px 8px; }

/* ---- splitter ---- */
QSplitter#split::handle { background:transparent; }
QSplitter#split::handle:hover { background:#1b2433; border-radius:3px; }
"""


def main():
    app = QApplication(sys.argv)
    app.setApplicationName("FastMedia")
    app.setStyleSheet(DARK_QSS)
    start_path = sys.argv[1] if len(sys.argv) > 1 else None
    w = FastMedia(start_path)
    w.show()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
