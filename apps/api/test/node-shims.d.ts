// Minimal ambient declarations for Node builtins used only by tests.
// The Worker tsconfig intentionally ships only @cloudflare/workers-types,
// so explicit `node:` imports in tests would otherwise be untyped.
declare module "node:child_process" {
  export function execFileSync(
    file: string,
    args: string[],
    options?: { encoding?: string; input?: string; maxBuffer?: number },
  ): string;
}
declare module "node:fs" {
  export function readdirSync(path: string): string[];
  export function readFileSync(path: string, encoding: string): string;
}
declare module "node:path" {
  export function join(...parts: string[]): string;
  export function dirname(path: string): string;
}
declare module "node:url" {
  export function fileURLToPath(url: string): string;
}
interface ImportMeta {
  url: string;
}
