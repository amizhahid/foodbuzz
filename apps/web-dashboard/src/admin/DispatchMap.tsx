import { useEffect, useRef } from "react";
import L from "leaflet";
import "leaflet/dist/leaflet.css";
import { useResource } from "../shared";
import { formatTime } from "../api";

type Point = {
  lat: number | null;
  lng: number | null;
  name: string;
  seen?: number;
};
type Snapshot = {
  stores: Point[];
  riders: Point[];
  deliveries: Point[];
  zones: { name: string; polygon: string }[];
};
const colors = { stores: "#8e0b30", riders: "#087b61", deliveries: "#da7116" };
export default function DispatchMap() {
  const ref = useRef<HTMLDivElement>(null);
  const map = useRef<L.Map>();
  const { data, error } = useResource<Snapshot>("/v1/admin/map", 0, 60000);
  useEffect(() => {
    const m = L.map(ref.current!).setView([23.8, 90.4], 10);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      attribution:
        '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
    }).addTo(m);
    map.current = m;
    return () => {
      m.remove();
      map.current = undefined;
    };
  }, []);
  const fitted = useRef(false);
  useEffect(() => {
    if (!map.current || !data) return;
    const m = map.current,
      group = L.featureGroup().addTo(m);
    const label = (name: string) => {
      const el = document.createElement("span");
      el.textContent = name;
      return el;
    };
    for (const z of data.zones) {
      try {
        const points = JSON.parse(z.polygon).map(([x, y]: number[]) => [y, x]);
        L.polygon(points, { color: "#9d659c", weight: 1, fillOpacity: 0.06 })
          .bindTooltip(label(z.name))
          .addTo(group);
      } catch {
        continue;
      }
    }
    for (const key of Object.keys(colors) as (keyof typeof colors)[]) {
      for (const p of data[key]) {
        if (p.lat == null || p.lng == null) continue;
        L.circleMarker([p.lat, p.lng], {
          radius: 7,
          color: "white",
          weight: 2,
          fillColor: colors[key],
          fillOpacity: 1,
        })
          .bindPopup(
            label(
              p.name +
                (key === "riders"
                  ? ` · Last seen: ${p.seen ? formatTime(p.seen) : "unknown"}`
                  : ""),
            ),
          )
          .addTo(group);
      }
    }
    if (!fitted.current && group.getBounds().isValid()) {
      m.fitBounds(group.getBounds().pad(0.1), { maxZoom: 14 });
      fitted.current = true;
    }
    return () => {
      group.remove();
    };
  }, [data]);
  return (
    <section className="card">
      <div className="row">
        {Object.entries(colors).map(([key, color]) => (
          <b key={key} className="label">
            <i className="dot" style={{ background: color }} />
            {key}
          </b>
        ))}
      </div>
      <p>
        {error ||
          (!data
            ? "Loading locations…"
            : "Last known positions · Refreshes every minute while visible")}
      </p>
      <div ref={ref} style={{ height: "60vh", marginTop: 16, zIndex: 0 }} />
    </section>
  );
}
