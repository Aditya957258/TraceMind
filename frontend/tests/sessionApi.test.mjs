import test from "node:test";
import assert from "node:assert/strict";

import {
  apiRequest,
  ApiRequestError,
} from "../src/sessionApi.ts";

const cases = [
  ["1", "1 second"],
  ["30", "30 seconds"],
  ["60", "1 minute"],
  ["61", "2 minutes"],
  ["300", "5 minutes"],
  [null, null],
  ["invalid", null],
  ["-1", null],
  ["0", null],
  ["1.5", null],
  ["999999999999999999999", null],
];

for (const [header, duration] of cases) {
  test(`handles Retry-After: ${header}`, async (t) => {
    const headers = new Headers();

    if (header !== null) {
      headers.set("Retry-After", header);
    }

    const fetchMock = t.mock.method(
      globalThis,
      "fetch",
      async () => new Response(null, {
        status: 429,
        headers,
      }),
    );

    await assert.rejects(
      () => apiRequest("/auth/me"),
      (error) => {
        assert.ok(error instanceof ApiRequestError);
        assert.equal(error.status, 429);

        assert.equal(
          error.message,
          duration === null
            ? "Too many requests. Please wait and try again."
            : `Too many requests. Please try again in ${duration}.`,
        );

        return true;
      },
    );

    assert.equal(fetchMock.mock.callCount(), 1);
  });
}

test("preserves non-rate-limit API errors", async (t) => {
  t.mock.method(
    globalThis,
    "fetch",
    async () => new Response(
      JSON.stringify({ message: "Access denied." }),
      { status: 403 },
    ),
  );

  await assert.rejects(
    () => apiRequest("/auth/me"),
    (error) => {
      assert.ok(error instanceof ApiRequestError);
      assert.equal(error.status, 403);
      assert.equal(error.message, "Access denied.");
      return true;
    },
  );
});
