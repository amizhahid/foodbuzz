import { randomId } from "./crypto";

/** Shared order state machine + event helper (partner / rider / admin routes). */

export type OrderStatus =
  | "placed" | "accepted" | "rejected" | "preparing" | "ready"
  | "picked_up" | "on_the_way" | "delivered" | "cancelled";

export const TERMINAL_STATUSES: OrderStatus[] = ["delivered", "cancelled", "rejected"];

/** Allowed next statuses from each state (enforced by every transition endpoint). */
export const ALLOWED_TRANSITIONS: Record<OrderStatus, OrderStatus[]> = {
  placed: ["accepted", "rejected", "cancelled"],
  accepted: ["preparing", "cancelled"],
  preparing: ["ready", "cancelled"],
  ready: ["picked_up", "on_the_way"],
  picked_up: ["on_the_way", "delivered"],
  on_the_way: ["delivered"],
  delivered: [],
  cancelled: [],
  rejected: [],
};

export function canTransition(from: string, to: string): boolean {
  const allowed = ALLOWED_TRANSITIONS[from as OrderStatus];
  return Boolean(allowed && allowed.includes(to as OrderStatus));
}

export function eventStatement(
  db: D1Database,
  orderId: string,
  status: string,
  note: string | null,
  actorType: string,
  actorId: string | null,
  now: number,
): D1PreparedStatement {
  return db
    .prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(randomId(), orderId, status, note, actorType, actorId, now);
}
