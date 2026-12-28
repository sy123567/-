const pendingKeys = new Map<string, string>();

export function mutationScope(method: string, path: string, body?: BodyInit | null): string {
  const payload = typeof body === "string" ? body : "";
  return `${method.toUpperCase()} ${path} ${payload}`;
}

export function keyForMutation(scope: string): string {
  const existing = pendingKeys.get(scope);
  if (existing) return existing;
  const created = crypto.randomUUID();
  pendingKeys.set(scope, created);
  return created;
}

export function settleMutation(scope: string, outcome: "success" | "retryable" | "failed"): void {
  if (outcome === "retryable") return;
  pendingKeys.delete(scope);
}

export function pendingKeyCount(): number {
  return pendingKeys.size;
}

export function resetPendingKeys(): void {
  pendingKeys.clear();
}
