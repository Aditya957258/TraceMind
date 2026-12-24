import test from "node:test";
import assert from "node:assert/strict";

import {
  apiRequest,
  ApiRequestError,
  bindSessionAccount,
  changeAccountPassword,
} from "../src/sessionApi.ts";

import {
  validatePasswordChange,
} from "../src/passwordValidation.ts";

const ACCOUNT = "12345678-1234-1234-1234-123456789abc";
const CURRENT = "CurrentPassword123";
const NEXT = "NewPassword456";

const validationCases = [
  ["valid password", CURRENT, NEXT, NEXT, null],
  ["empty current password", "", NEXT, NEXT, /current password/i],
  ["short password", CURRENT, "Ab1", "Ab1", /6 characters/],
  ["missing uppercase", CURRENT, "password123", "password123", /uppercase/],
  ["missing lowercase", CURRENT, "PASSWORD123", "PASSWORD123", /lowercase/],
  ["missing digit", CURRENT, "Password", "Password", /digit/],
  ["unchanged password", CURRENT, CURRENT, CURRENT, /differ/],
  ["confirmation mismatch", CURRENT, NEXT, "Different123", /match/],
  ["control character", CURRENT, "Password1\u0000", "Password1\u0000", /invalid characters/],
  ["unpaired surrogate", CURRENT, "Password1\uD800", "Password1\uD800", /invalid characters/],
  ["Unicode password", CURRENT, "Password1😀", "Password1😀", null],
  ["72-byte boundary", CURRENT, "Ab1" + "x".repeat(69), "Ab1" + "x".repeat(69), null],
  ["73-byte password", CURRENT, "Ab1" + "x".repeat(70), "Ab1" + "x".repeat(70), /72 UTF-8 bytes/],
  ["multibyte overflow", CURRENT, "Ab1" + "😀".repeat(18), "Ab1" + "😀".repeat(18), /72 UTF-8 bytes/],
];

for (const [name, current, next, confirmation, expected] of validationCases) {
  test(`password validation: ${name}`, () => {
    const result = validatePasswordChange(
      current,
      next,
      confirmation,
    );

    if (expected === null) {
      assert.equal(result, null);
    } else {
      assert.match(result, expected);
    }
  });
}

function csrfResponse() {
  return new Response(JSON.stringify({
    headerName: "X-CSRF-TOKEN",
    token: "test-csrf-token",
  }), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
}

test("password change sends secure request and clears account binding", async (t) => {
  bindSessionAccount(ACCOUNT);
  t.after(() => bindSessionAccount(null));

  const requests = [];

  t.mock.method(globalThis, "fetch", async (url, init) => {
    requests.push({ url, init });

    if (url.endsWith("/auth/csrf")) {
      return csrfResponse();
    }

    return new Response(null, { status: 204 });
  });

  await changeAccountPassword(ACCOUNT, CURRENT, NEXT);

  assert.equal(requests.length, 2);
  assert.equal(requests[0].url, "/api/v1/auth/csrf");

  const request = requests[1];

  assert.equal(request.url, "/api/v1/auth/change-password");
  assert.equal(request.init.method, "POST");
  assert.equal(request.init.credentials, "include");
  assert.equal(request.init.cache, "no-store");

  const headers = new Headers(request.init.headers);

  assert.equal(headers.get("X-TraceMind-Account"), ACCOUNT);
  assert.equal(headers.get("X-CSRF-TOKEN"), "test-csrf-token");
  assert.equal(headers.get("Content-Type"), "application/json");

  assert.deepEqual(JSON.parse(request.init.body), {
    currentPassword: CURRENT,
    newPassword: NEXT,
  });

  await assert.rejects(
    () => apiRequest("/projects"),
    (error) =>
      error instanceof ApiRequestError &&
      error.status === 401,
  );

  assert.equal(requests.length, 2);
});

test("password change rejects mismatched account before network request", async (t) => {
  bindSessionAccount(ACCOUNT);
  t.after(() => bindSessionAccount(null));

  const fetchMock = t.mock.method(
    globalThis,
    "fetch",
    async () => {
      throw new Error("Unexpected network request");
    },
  );

  await assert.rejects(
    () => changeAccountPassword("wrong-account", CURRENT, NEXT),
    (error) =>
      error instanceof ApiRequestError &&
      error.status === 401,
  );

  assert.equal(fetchMock.mock.callCount(), 0);
});

for (const status of [400, 401, 403, 429]) {
  test(`password change preserves HTTP ${status} failure`, async (t) => {
    bindSessionAccount(ACCOUNT);
    t.after(() => bindSessionAccount(null));

    t.mock.method(globalThis, "fetch", async (url) => {
      if (url.endsWith("/auth/csrf")) {
        return csrfResponse();
      }

      if (url.endsWith("/projects")) {
        return new Response("[]", { status: 200 });
      }

      return new Response(
        JSON.stringify({ message: "Password change rejected." }),
        {
          status,
          headers: {
            "Content-Type": "application/json",
            "Retry-After": "60",
          },
        },
      );
    });

    await assert.rejects(
      () => changeAccountPassword(ACCOUNT, CURRENT, NEXT),
      (error) => {
        assert.ok(error instanceof ApiRequestError);
        assert.equal(error.status, status);

        if (status === 429) {
          assert.match(error.message, /1 minute/);
        }

        return true;
      },
    );

    // A rejected password change must not clear account binding.
    assert.deepEqual(await apiRequest("/projects"), []);
  });
}
