#!/usr/bin/env python3
"""DirSync window: folder pairs, Sync button, progress, and auto-sync when the phone is plugged in."""

from __future__ import annotations

import sys
import time
from pathlib import Path

from PySide6.QtCore import QObject, QThread, QTimer, Qt, Signal
from PySide6.QtGui import QAction, QFont, QIcon
from PySide6.QtWidgets import (
    QAbstractItemView, QApplication, QCheckBox, QComboBox, QDialog, QDialogButtonBox, QFileDialog,
    QFormLayout, QHBoxLayout, QHeaderView, QLabel, QLineEdit, QListWidget, QMainWindow, QMessageBox,
    QPlainTextEdit, QProgressBar, QPushButton, QRadioButton, QTableWidget, QTableWidgetItem,
    QVBoxLayout, QWidget,
)

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dirsync  # noqa: E402
from dirsync import Config, Pair, SyncError  # noqa: E402

MODE_LABELS = {"two-way": "⇄  Both ways", "phone-to-pc": "→  Phone to PC (backup)", "pc-to-phone": "←  PC to phone"}


# ----------------------------------------------------------------------------- background work


class SyncWorker(QObject):
    log = Signal(str)
    progress = Signal(int, int)  # bytes done, bytes planned (for the current pair)
    finished = Signal(bool)

    def __init__(self, names: list[str], dry_run: bool):
        super().__init__()
        self.names, self.dry_run = names, dry_run
        self.done = self.total = 0

    def run(self) -> None:
        ok = False
        try:
            with dirsync.sync_lock():
                ok = self._run()
        except SyncError as e:
            self.log.emit(str(e))
        self.finished.emit(ok)

    def _run(self) -> bool:
        ok = False
        try:
            cfg = Config.load()
            pairs = [cfg.pair(n) for n in self.names] if self.names else cfg.pairs
            remote = dirsync.connect(cfg, self.log.emit)
            ok = True
            try:
                self.log.emit(f"Connected to {remote.info.get('device', 'phone')}.")
                for p in pairs:
                    self.log.emit(f"\n[{p.name}] phone:{p.phone} {dirsync.arrow_for(p.mode)} {p.local}"
                                  + ("  (preview)" if self.dry_run else ""))
                    try:
                        res = dirsync.sync_pair(remote, p, dry_run=self.dry_run, log=self.log.emit,
                                                on_bytes=self._bytes, on_plan=self._plan)
                        self.log.emit(res.summary())
                        ok &= res.errors == 0
                    except SyncError as e:
                        self.log.emit(str(e))
                        ok = False
            finally:
                remote.close()
        except SyncError as e:
            self.log.emit(str(e))
        except OSError as e:
            self.log.emit(f"Lost the connection to the phone: {e}")
        except Exception as e:  # keep the window alive whatever happens
            self.log.emit(f"Error: {e!r}")
        return ok

    def _plan(self, files: int, size: int) -> None:
        self.done, self.total = 0, size
        self.progress.emit(0, size)

    def _bytes(self, n: int) -> None:
        self.done += n
        self.progress.emit(self.done, self.total)


class PhoneWatcher(QObject):
    """Checks every few seconds whether the phone is connected."""
    changed = Signal(bool)

    def run(self) -> None:
        last = None
        while not QThread.currentThread().isInterruptionRequested():
            now = dirsync.phone_connected(Config.load())
            if now != last:
                self.changed.emit(now)
                last = now
            for _ in range(30):
                if QThread.currentThread().isInterruptionRequested():
                    return
                time.sleep(0.1)


class BrowseWorker(QObject):
    result = Signal(bool, list, str)

    def __init__(self, path: str):
        super().__init__()
        self.path = path

    def run(self) -> None:
        try:
            remote = dirsync.connect(Config.load(), lambda m: None)
            try:
                exists, entries = remote.dirs(self.path)
            finally:
                remote.close()
            self.result.emit(exists, [e[0] for e in entries if e[1]], "")
        except Exception as e:
            self.result.emit(False, [], str(e))


def run_in_thread(owner, worker: QObject, *connections) -> QThread:
    thread = QThread(owner)
    worker.moveToThread(thread)
    thread.started.connect(worker.run)
    thread.worker = worker  # keep it alive
    for signal, slot in connections:
        signal.connect(slot)
    thread.start()
    return thread


# ----------------------------------------------------------------------------- dialogs


class PhoneFolderDialog(QDialog):
    """Pick a folder on the phone by browsing it."""

    def __init__(self, parent, start: str = ""):
        super().__init__(parent)
        self.setWindowTitle("Choose a folder on the phone")
        self.resize(420, 480)
        self.path = start.strip("/")
        self.where = QLabel()
        self.list = QListWidget()
        self.list.itemDoubleClicked.connect(lambda item: self.open(f"{self.path}/{item.text()}".strip("/")))
        up = QPushButton("⬆ Up")
        up.clicked.connect(lambda: self.open(self.path.rpartition("/")[0]))
        buttons = QDialogButtonBox(QDialogButtonBox.Ok | QDialogButtonBox.Cancel)
        buttons.button(QDialogButtonBox.Ok).setText("Use this folder")
        buttons.accepted.connect(self.accept)
        buttons.rejected.connect(self.reject)
        lay = QVBoxLayout(self)
        top = QHBoxLayout()
        top.addWidget(up)
        top.addWidget(self.where, 1)
        lay.addLayout(top)
        lay.addWidget(self.list)
        lay.addWidget(QLabel("Double-click a folder to open it."))
        lay.addWidget(buttons)
        self.open(self.path)

    def open(self, path: str) -> None:
        self.path = path
        self.where.setText("Phone: /" + path)
        self.list.clear()
        self.list.addItem("Loading…")
        self.thread = run_in_thread(self, BrowseWorker(path))
        self.thread.worker.result.connect(self.show_entries)
        self.thread.worker.result.connect(self.thread.quit)

    def show_entries(self, exists: bool, names: list, error: str) -> None:
        self.list.clear()
        if error:
            self.list.addItem(error)
        elif not exists:
            self.list.addItem("(this folder does not exist yet — it will be created)")
        else:
            self.list.addItems(names)


class PairDialog(QDialog):
    def __init__(self, parent, pair: Pair | None = None, names: set[str] = frozenset()):
        super().__init__(parent)
        self.setWindowTitle("Edit folder pair" if pair else "Add folder pair")
        self.taken = names
        self.name = QLineEdit(pair.name if pair else "")
        self.phone = QLineEdit(pair.phone if pair else "")
        self.phone.setPlaceholderText("e.g. DCIM/Camera")
        self.local = QLineEdit(pair.local if pair else "")
        self.mode = QComboBox()
        for key, label in MODE_LABELS.items():
            self.mode.addItem(label, key)
        if pair:
            self.mode.setCurrentIndex(list(MODE_LABELS).index(pair.mode))
        self.deletes = QCheckBox("Pass deletions on (deleted files go to a .dirsync-trash folder)")
        self.deletes.setChecked(pair.deletes if pair else True)
        self.mode.currentIndexChanged.connect(lambda: self.deletes.setChecked(self.mode.currentData() == "two-way"))
        self.exclude = QLineEdit(", ".join(pair.exclude) if pair else "")
        self.exclude.setPlaceholderText("e.g. *.tmp, cache")

        browse_phone = QPushButton("Browse…")
        browse_phone.clicked.connect(self.pick_phone)
        browse_local = QPushButton("Browse…")
        browse_local.clicked.connect(self.pick_local)
        row_phone = QHBoxLayout(); row_phone.addWidget(self.phone, 1); row_phone.addWidget(browse_phone)
        row_local = QHBoxLayout(); row_local.addWidget(self.local, 1); row_local.addWidget(browse_local)

        form = QFormLayout(self)
        form.addRow("Name", self.name)
        form.addRow("Phone folder", row_phone)
        form.addRow("PC folder", row_local)
        form.addRow("Direction", self.mode)
        form.addRow("", self.deletes)
        form.addRow("Skip", self.exclude)
        buttons = QDialogButtonBox(QDialogButtonBox.Ok | QDialogButtonBox.Cancel)
        buttons.accepted.connect(self.check)
        buttons.rejected.connect(self.reject)
        form.addRow(buttons)
        self.resize(560, 0)

    def pick_phone(self) -> None:
        d = PhoneFolderDialog(self, self.phone.text())
        if d.exec():
            self.phone.setText(d.path)

    def pick_local(self) -> None:
        path = QFileDialog.getExistingDirectory(self, "Choose a folder on this computer", self.local.text() or str(Path.home()))
        if path:
            self.local.setText(path)
            if not self.name.text():
                self.name.setText(Path(path).name.lower())

    def check(self) -> None:
        try:
            self.result_pair = Pair(
                name=self.name.text().strip(),
                phone=dirsync.clean_phone_path(self.phone.text()),
                local=str(Path(self.local.text().strip()).expanduser().resolve()),
                mode=self.mode.currentData(),
                deletes=self.deletes.isChecked(),
                exclude=[x.strip() for x in self.exclude.text().split(",") if x.strip()],
            )
        except SyncError as e:
            QMessageBox.warning(self, "DirSync", str(e))
            return
        if not self.result_pair.name or "/" in self.result_pair.name:
            QMessageBox.warning(self, "DirSync", "Give the pair a short name.")
        elif self.result_pair.name in self.taken:
            QMessageBox.warning(self, "DirSync", "That name is already used.")
        elif not self.local.text().strip():
            QMessageBox.warning(self, "DirSync", "Choose a folder on this computer.")
        else:
            self.accept()


class ConnectionDialog(QDialog):
    def __init__(self, parent, cfg: Config):
        super().__init__(parent)
        self.setWindowTitle("Connection")
        self.usb = QRadioButton("USB (fast; needs USB debugging on the phone)")
        self.wifi = QRadioButton("Wi-Fi")
        (self.wifi if cfg.wifi else self.usb).setChecked(True)
        self.host = QLineEdit(cfg.wifi or "")
        self.host.setPlaceholderText("phone IP address, shown in the app")
        self.token = QLineEdit(cfg.token)
        self.token.setFont(QFont("monospace"))
        form = QFormLayout(self)
        form.addRow(self.usb)
        form.addRow(self.wifi, self.host)
        form.addRow("Pairing code", self.token)
        form.addRow(QLabel("Over USB the code is sent to the phone automatically.\n"
                           "For Wi-Fi only, copy it from the app on the phone."))
        buttons = QDialogButtonBox(QDialogButtonBox.Ok | QDialogButtonBox.Cancel)
        buttons.accepted.connect(self.accept)
        buttons.rejected.connect(self.reject)
        form.addRow(buttons)


# ----------------------------------------------------------------------------- main window


class Window(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle("DirSync")
        self.setWindowIcon(QIcon.fromTheme("folder-sync", QIcon.fromTheme("view-refresh")))
        self.resize(900, 620)
        self.sync_thread: QThread | None = None
        self.connected = False

        self.status = QLabel("Looking for the phone…")
        self.status.setStyleSheet("font-weight: 600; padding: 4px 0;")
        conn = QPushButton("Connection…")
        conn.clicked.connect(self.edit_connection)
        top = QHBoxLayout()
        top.addWidget(self.status, 1)
        top.addWidget(conn)

        self.table = QTableWidget(0, 5)
        self.table.setHorizontalHeaderLabels(["Name", "Phone folder", "", "PC folder", "Last sync"])
        self.table.verticalHeader().hide()
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setEditTriggers(QAbstractItemView.NoEditTriggers)
        h = self.table.horizontalHeader()
        h.setSectionResizeMode(QHeaderView.ResizeToContents)
        h.setSectionResizeMode(3, QHeaderView.Stretch)
        self.table.doubleClicked.connect(self.edit_pair)

        add, edit, remove = QPushButton("Add…"), QPushButton("Edit…"), QPushButton("Remove")
        add.clicked.connect(self.add_pair)
        edit.clicked.connect(self.edit_pair)
        remove.clicked.connect(self.remove_pair)
        self.preview = QPushButton("Preview")
        self.preview.setToolTip("Show what a sync would do, without changing anything")
        self.preview.clicked.connect(lambda: self.start_sync(dry_run=True, selected_only=True))
        self.sync_btn = QPushButton("Sync now")
        self.sync_btn.setDefault(True)
        self.sync_btn.setStyleSheet("font-weight: 600; padding: 6px 18px;")
        self.sync_btn.setToolTip("Syncs the selected pairs, or all pairs if none is selected")
        self.sync_btn.clicked.connect(lambda: self.start_sync(dry_run=False, selected_only=True))
        buttons = QHBoxLayout()
        for b in (add, edit, remove):
            buttons.addWidget(b)
        buttons.addStretch(1)
        buttons.addWidget(self.preview)
        buttons.addWidget(self.sync_btn)

        self.auto = QCheckBox("Sync automatically when the phone is plugged in")
        self.auto.setChecked(True)
        self.progress = QProgressBar()
        self.progress.setVisible(False)
        self.log = QPlainTextEdit()
        self.log.setReadOnly(True)
        self.log.setFont(QFont("monospace", 9))

        lay = QVBoxLayout()
        lay.addLayout(top)
        lay.addWidget(self.table, 2)
        lay.addLayout(buttons)
        lay.addWidget(self.auto)
        lay.addWidget(self.progress)
        lay.addWidget(self.log, 3)
        central = QWidget()
        central.setLayout(lay)
        self.setCentralWidget(central)

        quit_action = QAction("Quit", self, shortcut="Ctrl+Q", triggered=self.close)
        self.addAction(quit_action)

        self.refresh()
        self.watcher = run_in_thread(self, PhoneWatcher())
        self.watcher.worker.changed.connect(self.phone_changed)
        # While connected, sync again every 15 minutes.
        self.timer = QTimer(self, interval=15 * 60 * 1000, timeout=self.periodic)
        self.timer.start()

    # --- pairs
    def refresh(self) -> None:
        self.cfg = Config.load()
        self.table.setRowCount(len(self.cfg.pairs))
        for row, p in enumerate(self.cfg.pairs):
            st = dirsync.state_path(p)
            last = time.strftime("%d %b %H:%M", time.localtime(st.stat().st_mtime)) if st.exists() else "never"
            for col, text in enumerate([p.name, p.phone, dirsync.arrow_for(p.mode), p.local, last]):
                item = QTableWidgetItem(text)
                if col == 2:
                    item.setTextAlignment(Qt.AlignCenter)
                    item.setToolTip(MODE_LABELS[p.mode])
                self.table.setItem(row, col, item)
        self.sync_btn.setEnabled(bool(self.cfg.pairs) and self.sync_thread is None)
        self.preview.setEnabled(bool(self.cfg.pairs) and self.sync_thread is None)

    def selected(self) -> Pair | None:
        rows = self.selected_rows()
        return self.cfg.pairs[rows[0]] if rows else None

    def selected_rows(self) -> list[int]:
        return sorted({i.row() for i in self.table.selectedIndexes()})

    def add_pair(self) -> None:
        d = PairDialog(self, names={p.name for p in self.cfg.pairs})
        if d.exec():
            self.cfg.pairs.append(d.result_pair)
            self.cfg.save()
            self.refresh()

    def edit_pair(self) -> None:
        p = self.selected()
        if not p:
            return
        d = PairDialog(self, p, names={q.name for q in self.cfg.pairs} - {p.name})
        if d.exec():
            i = self.cfg.pairs.index(p)
            if d.result_pair.name != p.name:
                dirsync.state_path(p).unlink(missing_ok=True)
            self.cfg.pairs[i] = d.result_pair
            self.cfg.save()
            self.refresh()

    def remove_pair(self) -> None:
        p = self.selected()
        if p and QMessageBox.question(self, "DirSync", f"Stop syncing '{p.name}'? No files are deleted.") == QMessageBox.Yes:
            self.cfg.pairs.remove(p)
            self.cfg.save()
            dirsync.state_path(p).unlink(missing_ok=True)
            self.refresh()

    def edit_connection(self) -> None:
        d = ConnectionDialog(self, self.cfg)
        if d.exec():
            self.cfg.wifi = d.host.text().strip() if d.wifi.isChecked() and d.host.text().strip() else None
            self.cfg.token = d.token.text().strip() or self.cfg.token
            self.cfg.save()
            self.refresh()

    # --- syncing
    def phone_changed(self, connected: bool) -> None:
        self.connected = connected
        how = f"Wi-Fi ({self.cfg.wifi})" if self.cfg.wifi else "USB"
        self.status.setText(f"● Phone connected ({how})" if connected else f"○ No phone ({how}). Plug it in with USB debugging on.")
        self.status.setStyleSheet(f"font-weight: 600; padding: 4px 0; color: {'#15803d' if connected else '#b45309'};")
        if connected and self.auto.isChecked() and self.cfg.pairs:
            self.start_sync(dry_run=False)

    def periodic(self) -> None:
        if self.connected and self.auto.isChecked() and self.cfg.pairs:
            self.start_sync(dry_run=False)

    def start_sync(self, dry_run: bool, selected_only: bool = False) -> None:
        if self.sync_thread is not None:
            return
        names = [self.cfg.pairs[r].name for r in self.selected_rows()] if selected_only else []
        self.log.appendPlainText(time.strftime("\n— %H:%M:%S ") + ("Preview" if dry_run else "Sync") + " —")
        self.progress.setVisible(True)
        self.progress.setRange(0, 0)
        worker = SyncWorker(names, dry_run)
        worker.log.connect(self.log.appendPlainText)
        worker.progress.connect(self.on_progress)
        worker.finished.connect(self.sync_done)
        self.sync_thread = run_in_thread(self, worker)
        self.refresh()

    def on_progress(self, done: int, total: int) -> None:
        if total <= 0:
            self.progress.setRange(0, 0)
            return
        self.progress.setRange(0, 1000)
        self.progress.setValue(int(done * 1000 / total))
        self.progress.setFormat(f"{dirsync.human(done)} of {dirsync.human(total)}")

    def sync_done(self, ok: bool) -> None:
        self.sync_thread.quit()
        self.sync_thread.wait()
        self.sync_thread = None
        self.progress.setVisible(False)
        self.refresh()

    def closeEvent(self, event) -> None:
        self.watcher.requestInterruption()
        self.watcher.quit()
        self.watcher.wait(4000)
        if self.sync_thread:
            self.sync_thread.quit()
            self.sync_thread.wait(2000)
        super().closeEvent(event)


def main() -> None:
    app = QApplication(sys.argv)
    app.setApplicationName("DirSync")
    app.setDesktopFileName("dirsync")
    w = Window()
    w.show()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
