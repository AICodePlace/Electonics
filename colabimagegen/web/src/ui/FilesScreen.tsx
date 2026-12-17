import { useApp, A } from "../store";
import { GalleryScreen } from "./GalleryScreen";
import { LibraryScreen } from "./LibraryScreen";
import { CastScreen } from "./Extras";

/** Files: what you have made and kept. Gallery (photos and videos) and Stories (the kept ones), one switch apart. */
export function FilesScreen() {
  const tab = useApp((x) => x.tab);
  const mode = useApp((x) => x.mode);
  const reading = useApp((x) => x.libraryStory != null);
  const stories = mode !== "horror";  // no sex stories in horror mode
  const view = tab === "CAST" ? "CAST" : stories && tab === "LIBRARY" ? "LIBRARY" : "GALLERY";
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      {!(view === "LIBRARY" && reading) && (
        <div className="mode-switch files-switch">
          <button className={view === "GALLERY" ? "on" : ""} onClick={() => A.setTab("GALLERY")}>Gallery</button>
          {stories && <button className={view === "LIBRARY" ? "on" : ""} onClick={() => A.setTab("LIBRARY")}>Stories</button>}
          <button className={view === "CAST" ? "on" : ""} onClick={() => A.setTab("CAST")}>Cast</button>
        </div>
      )}
      <div style={{ flex: 1, minHeight: 0, overflowY: "auto" }}>{view === "GALLERY" ? <GalleryScreen /> : view === "CAST" ? <CastScreen /> : <LibraryScreen />}</div>
    </div>
  );
}
