import { describe, expect, it } from "vitest";
import { validateManualAdjustment } from "../src/lib/wallet";
import { walletTxnStatus } from "../src/routes/wallet";

describe("validateManualAdjustment", () => {
  const ok = { amountPoisha: 5000, reason: "Goodwill credit", idempotencyKey: "adj-00000001" };

  it("accepts well-formed positive and negative adjustments", () => {
    expect(validateManualAdjustment(ok)).toBeNull();
    expect(validateManualAdjustment({ ...ok, amountPoisha: -5000 })).toBeNull();
  });

  it("rejects zero and fractional amounts", () => {
    expect(validateManualAdjustment({ ...ok, amountPoisha: 0 })).toBe("valid_adjustment_amount_required");
    expect(validateManualAdjustment({ ...ok, amountPoisha: 10.5 })).toBe("valid_adjustment_amount_required");
  });

  it("rejects oversized amounts", () => {
    expect(validateManualAdjustment({ ...ok, amountPoisha: 10_000_001 })).toBe("adjustment_amount_too_large");
    expect(validateManualAdjustment({ ...ok, amountPoisha: -10_000_001 })).toBe("adjustment_amount_too_large");
  });

  it("requires a meaningful reason and a proper idempotency key", () => {
    expect(validateManualAdjustment({ ...ok, reason: "x" })).toBe("adjustment_reason_required");
    expect(validateManualAdjustment({ ...ok, reason: "   " })).toBe("adjustment_reason_required");
    expect(validateManualAdjustment({ ...ok, idempotencyKey: "short" })).toBe("valid_idempotency_key_required");
  });
});

describe("walletTxnStatus", () => {
  const base = { amount_poisha: 1000, has_debit: 0, has_release: 0 };

  it("maps kinds to customer-facing statuses", () => {
    expect(walletTxnStatus({ ...base, kind: "refund_credit" })).toBe("credited");
    expect(walletTxnStatus({ ...base, kind: "reversal" })).toBe("credited");
    expect(walletTxnStatus({ ...base, kind: "manual_adjustment", amount_poisha: 500 })).toBe("credited");
    expect(walletTxnStatus({ ...base, kind: "manual_adjustment", amount_poisha: -500 })).toBe("spent");
    expect(walletTxnStatus({ ...base, kind: "debit" })).toBe("spent");
    expect(walletTxnStatus({ ...base, kind: "release" })).toBe("released");
  });

  it("reservation lifecycle: pending -> spent / released", () => {
    expect(walletTxnStatus({ ...base, kind: "reservation" })).toBe("pending");
    expect(walletTxnStatus({ ...base, kind: "reservation", has_debit: 1 })).toBe("spent");
    expect(walletTxnStatus({ ...base, kind: "reservation", has_release: 1 })).toBe("released");
  });
});
