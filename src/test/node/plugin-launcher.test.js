/*
 * Tests the download of the Claude Code plugin launcher against a local HTTP stub on a free port.
 * Run with "node --test src/test/node/plugin-launcher.test.js"; LauncherBehaviourTest does so in the Maven build.
 */
"use strict";

const assert = require("node:assert");
const fs = require("node:fs");
const http = require("node:http");
const https = require("node:https");
const os = require("node:os");
const path = require("node:path");
const { after, before, test } = require("node:test");

// The launcher only speaks HTTPS; the stub has no certificate, so the request is sent as plain HTTP.
https.get = (url, listener) => http.get(url.replace(/^https:/, "http:"), listener);

const { download } = require("../../../plugins/fxpilot/server/index.js");

const routes = {
  "/jar": (response) => response.end("jar bytes"),
  "/relative": (response) => redirect(response, "/jar"),
  "/absolute": (response) => redirect(response, base + "/relative"),
  "/loop": (response) => redirect(response, "/loop"),
  "/invalid": (response) => redirect(response, "https://["),
  "/truncated": (response) => {
    response.writeHead(200, { "Content-Length": "100" });
    response.write("jar");
    setTimeout(() => response.destroy(), 50);
  },
};
let server;
let base;
let dir;

function redirect(response, location) {
  response.writeHead(302, { Location: location });
  response.end();
}

before(async () => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), "fxpilot-launcher-"));
  server = http.createServer((request, response) => {
    const route = routes[request.url];
    if (route) {
      route(response);
    } else {
      response.writeHead(404);
      response.end();
    }
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  base = "https://127.0.0.1:" + server.address().port;
});

after(() => {
  server.close();
  server.closeAllConnections();
  fs.rmSync(dir, { recursive: true, force: true });
});

for (const route of ["/jar", "/relative", "/absolute"]) {
  test("downloads " + route, async () => {
    const file = path.join(dir, route.slice(1));
    await download(base + route, file, 5);
    assert.strictEqual(fs.readFileSync(file, "utf8"), "jar bytes");
  });
}

for (const [route, message] of [["/loop", /too many redirects/], ["/invalid", /invalid redirect/],
  ["/missing", /HTTP 404/], ["/truncated", /aborted/]]) {
  test("rejects " + route, async () => {
    await assert.rejects(download(base + route, path.join(dir, "rejected" + route.slice(1)), 3), message);
  });
}
