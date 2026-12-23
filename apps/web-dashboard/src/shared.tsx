import { useEffect, useRef, useState, type ReactNode } from "react";
import { X, type LucideIcon } from "lucide-react";
import { api, friendlyError } from "./api";

export function useResource<T>(
  path: string | null,
  revision = 0,
  interval = 0,
) {
  const [result, setResult] = useState<{
    path: string;
    data?: T;
    error?: string;
  }>();
  useEffect(() => {
    if (!path) return;
    let live = true,
      pending = false;
    const load = async () => {
      if (pending) return;
      pending = true;
      try {
        const data = await api.get<T>(path);
        if (live) setResult({ path, data });
      } catch (e) {
        if (live)
          setResult({
            path,
            error: friendlyError(
              e instanceof Error ? e.message : "load_failed",
            ),
          });
      } finally {
        pending = false;
      }
    };
    void load();
    const timer = interval
      ? window.setInterval(() => {
          if (!document.hidden) void load();
        }, interval)
      : undefined;
    return () => {
      live = false;
      clearInterval(timer);
    };
  }, [path, revision, interval]);
  return result?.path === path ? result : { data: undefined, error: undefined };
}
export function Drawer({
  title,
  children,
  close,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const node = ref.current!;
    node.showModal();
    return () => node.close();
  }, []);
  return (
    <dialog
      ref={ref}
      className="drawer"
      aria-label={title}
      onCancel={close}
      onClick={(e) => {
        if (
          e.target === e.currentTarget &&
          e.clientX < e.currentTarget.getBoundingClientRect().left
        )
          close();
      }}
    >
      <div className="between">
        <h2>{title}</h2>
        <button className="iconbtn" aria-label="Close" onClick={close}>
          <X />
        </button>
      </div>
      {children}
    </dialog>
  );
}
export function LaunchNotice({ launchAt }: { launchAt?: number }) {
  if (!launchAt) return null;
  const time = new Date(launchAt).toLocaleString("en-GB", {
    timeZone: "Asia/Dhaka", dateStyle: "medium", timeStyle: "short",
  });
  return <p>Reports exclude activity before {time} (Bangladesh time). Live balances and pending work include earlier records.</p>;
}

export function exportCSV(name: string, rows: (string | number)[][]) {
  const csv = rows
    .map((row) =>
      row
        .map((v) => {
          let text = String(v ?? "");
          if (typeof v === "string" && /^\s*[=+\-@\t\r]/.test(text))
            text = "'" + text;
          return `"${text.replace(/"/g, '""')}"`;
        })
        .join(","),
    )
    .join("\r\n");
  const link = document.createElement("a");
  link.href = URL.createObjectURL(
    new Blob(["\ufeff", csv], { type: "text/csv;charset=utf-8" }),
  );
  link.download = `FoodBuzz-${name}.csv`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
export function Metric({
  label,
  value,
  detail,
  icon: Icon,
  series,
}: {
  label: string;
  value: ReactNode;
  detail: ReactNode;
  icon: LucideIcon;
  series?: number[];
}) {
  const max = Math.max(1, ...(series ?? []));
  return (
    <div className="card metric">
      <div className="row">
        <span className="tile">
          <Icon />
        </span>
        {label}
      </div>
      <strong>{value}</strong>
      {series && series.some(Boolean) && (
        <svg
          aria-hidden="true"
          className="spark"
          viewBox="0 0 100 40"
          preserveAspectRatio="none"
        >
          <polyline
            points={series
              .map(
                (v, i) =>
                  `${(100 * i) / Math.max(1, series.length - 1)},${37 - (v / max) * 34}`,
              )
              .join(" ")}
            fill="none"
            stroke="currentColor"
            strokeWidth="2.6"
            strokeLinejoin="round"
          />
        </svg>
      )}
      <small>{detail}</small>
    </div>
  );
}
