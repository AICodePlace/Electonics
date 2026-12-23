import { noStories } from "../api";
import { useApp, A } from "../store";
import { GalleryScreen } from "./GalleryScreen";
import { LibraryScreen } from "./LibraryScreen";
import { CastScreen } from "./Extras";
import { LoraScreen } from "./LoraScreen";

/** Files: what you have made and kept. Gallery (photos and videos), Stories (the kept ones), Cast, and the LoRA explorer, one switch apart. */
export function FilesScreen() {
  const tab = useApp((x) => x.tab);
  const mode = useApp((x) => x.mode);
  const reading = useApp((x) => x.libraryStory != null);
  const stories = !noStories(mode);  // no sex stories in horror mode
  const view = tab === "CAST" ? "CAST" : tab === "LORAS" ? "LORAS" : stories && tab === "LIBRARY" ? "LIBRARY" : "GALLERY";
  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      {!(view === "LIBRARY" && reading) && (
        <div className="segmented files-switch">
          <button className={view === "GALLERY" ? "on" : ""} onClick={() => A.setTab("GALLERY")}>Gallery</button>
          {stories && <button className={view === "LIBRARY" ? "on" : ""} onClick={() => A.setTab("LIBRARY")}>Stories</button>}
          <button className={view === "CAST" ? "on" : ""} onClick={() => A.setTab("CAST")}>Cast</button>
          <button className={view === "LORAS" ? "on" : ""} onClick={() => A.setTab("LORAS")}>LoRAs</button>
        </div>
      )}
      <div style={{ flex: 1, minHeight: 0, overflowY: "auto" }}>{view === "GALLERY" ? <GalleryScreen /> : view === "CAST" ? <CastScreen /> : view === "LORAS" ? <LoraScreen /> : <LibraryScreen />}</div>
    </div>
  );
}
