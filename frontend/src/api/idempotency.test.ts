import assert from "node:assert/strict";
import test from "node:test";

import {
  keyForMutation,
  mutationScope,
  pendingKeyCount,
  resetPendingKeys,
  settleMutation,
} from "./idempotency.ts";

test("retry of the same unfinished mutation reuses the idempotency key", () => {
  resetPendingKeys();
  const scope = mutationScope("POST", "/api/plans/9/votes", '{"choice":"APPROVE"}');
  const first = keyForMutation(scope);
  settleMutation(scope, "retryable");
  const retry = keyForMutation(scope);
  assert.equal(retry, first);
  assert.equal(pendingKeyCount(), 1);
});

test("a successful mutation drops the key so the next click is a new operation", () => {
  resetPendingKeys();
  const scope = mutationScope("POST", "/api/plans/9/tally", "9");
  const first = keyForMutation(scope);
  settleMutation(scope, "success");
  const next = keyForMutation(scope);
  assert.notEqual(next, first);
});

test("different request bodies do not share a key", () => {
  resetPendingKeys();
  const approve = keyForMutation(mutationScope("POST", "/api/plans/9/votes", '{"choice":"APPROVE"}'));
  const reject = keyForMutation(mutationScope("POST", "/api/plans/9/votes", '{"choice":"REJECT"}'));
  assert.notEqual(approve, reject);
});
