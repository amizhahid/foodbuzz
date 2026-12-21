const STATUS_LABELS: Record<string, string> = {
  placed: "Placed",
  accepted: "Accepted",
  preparing: "Preparing",
  ready: "Ready",
  picked_up: "Picked up",
  on_the_way: "On the way",
  delivered: "Delivered",
  cancelled: "Cancelled",
  rejected: "Rejected",
  paid: "Paid",
  unpaid: "Unpaid",
  cod_due: "COD due",
  pending_verification: "Verifying payment",
  refunded: "Refunded",
  partially_refunded: "Partly refunded",
};

export function humanize(value: string): string {
  return (
    STATUS_LABELS[value] ??
    value.replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase())
  );
}

export function StatusPill({ status }: { status: string }) {
  return <span className={`pill s-${status}`}>{humanize(status)}</span>;
}

export function PaymentPill({ method, status }: { method: string; status: string }) {
  return (
    <span className={`pill s-${status}`}>
      {method.toUpperCase()} • {humanize(status)}
    </span>
  );
}
