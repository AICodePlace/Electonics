import { useEffect } from "react";
import { useApp } from "../store";
import { Chip } from "./common";

export const levelColor = (l: string) => (l === "error" ? "#ef4444" : l === "warn" ? "var(--busy)" : "var(--off)");

export function EventsScreen() {
  const events = useApp((x) => x.events);
  const state = useApp((x) => x.state);
  const filter = useApp((x) => x.eventsFilter);
  const only = filter === "problems";
  const setFilter = (f: "all" | "gpu" | "problems") => useApp.setState({ eventsFilter: f });
  useEffect(() => { useApp.setState({ unseenProblems: 0 }); }, [events.length]);
  const shown = [...events].reverse().filter((e) => (filter === "problems" ? e.level === "error" : filter === "gpu" ? e.gpu : true));
  const call = state?.colabCalls[0];
  return (
    <div className="page" style={{ padding: 0, gap: 0 }}>
      <div className="row" style={{ padding: "8px 16px" }}>
        <Chip on={filter === "all"} onClick={() => setFilter("all")}>All</Chip>
        <Chip on={filter === "gpu"} onClick={() => setFilter("gpu")}>GPU</Chip>
        <Chip on={only} onClick={() => setFilter("problems")}>Problems ({events.filter((e) => e.level === "error").length})</Chip>
        <span className="grow" />
        {call && <span className={"label " + (state?.stuck ? "warn" : "muted")}>colab {call.cmd} · {Math.floor(call.seconds)} s</span>}
      </div>
      {!shown.length ? <p className="body muted" style={{ padding: 32, textAlign: "center" }}>{only ? "No problems." : filter === "gpu" ? "No GPU activity yet: starts, stops and model loads appear here." : "No events yet. They appear here as the server works."}</p>
        : shown.map((e) => {
          const d = new Date(e.time * 1000);
          const today = Date.now() - d.getTime() < 20 * 3600 * 1000;
          return (
            <div key={e.id} className="event-row">
              <span className="dot" style={{ background: levelColor(e.level) }} />
              <div className="grow">
                <p className="body" style={e.level === "error" ? { color: levelColor("error") } : undefined}>{e.text}</p>
                <p className="tiny muted">{today ? d.toLocaleTimeString() : d.toLocaleString(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", second: "2-digit" })} · {e.kind}</p>
              </div>
            </div>
          );
        })}
    </div>
  );
}
