#!/usr/bin/env node
/*
 * FxPilot Claude Code plugin launcher.
 *
 * Claude Code ships Node. The FxPilot MCP server is a Java jar, so this launcher downloads the pinned jar from
 * Maven Central once, verifies its SHA-256, caches it in the plugin's data directory and starts it with Java 11+.
 * Set FXPILOT_JAR to use a local build instead.
 */
"use strict";

const { spawn } = require("node:child_process");
const crypto = require("node:crypto");
const fs = require("node:fs");
const https = require("node:https");
const os = require("node:os");
const path = require("node:path");

const VERSION = "1.2.0";
const SHA256 = "305f62b0bd9017150a7ac778d949eb850120d7920248dcc06f4c2e07f643f296";
const FILE = "fxpilot-" + VERSION + ".jar";
const URL = "https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/" + VERSION + "/" + FILE;
const java = process.env.FXPILOT_JAVA || "java";
const DOWNLOAD_TIMEOUT_MS = 30000;

function dataDir() {
  let base = process.env.CLAUDE_PLUGIN_DATA;
  if (!base) {
    let userName = "";
    try {
      userName = (os.userInfo().username || "");
    } catch (ignored) {
      // fall back to the home directory only
    }
    const suffix = crypto.createHash("sha256")
      .update(os.homedir() + "|" + userName)
      .digest("hex")
      .slice(0, 12);
    base = path.join(os.tmpdir(), "fxpilot-plugin-" + suffix);
  }
  fs.mkdirSync(base, { recursive: true, mode: 0o700 });
  try {
    fs.chmodSync(base, 0o700);
  } catch (ignored) {
    // best effort on platforms without POSIX permissions
  }
  return base;
}

function sha256(file) {
  return crypto.createHash("sha256").update(fs.readFileSync(file)).digest("hex");
}

function download(url, file, redirects) {
  return new Promise((resolve, reject) => {
    let settled = false;
    const done = (error) => {
      if (settled) {
        return;
      }
      settled = true;
      if (error) {
        reject(error);
      } else {
        resolve();
      }
    };
    const request = https.get(url, (response) => {
      if (response.statusCode >= 300 && response.statusCode < 400 && response.headers.location) {
        response.resume();
        if (redirects <= 0) {
          done(new Error("too many redirects for " + url));
          return;
        }
        const next = new URL(response.headers.location, url).toString();
        download(next, file, redirects - 1).then(() => done(), done);
        return;
      }
      if (response.statusCode !== 200) {
        response.resume();
        done(new Error("HTTP " + response.statusCode + " for " + url));
        return;
      }
      const out = fs.createWriteStream(file, { mode: 0o600, flags: "wx" });
      const fail = (error) => {
        response.destroy();
        out.destroy();
        done(error);
      };
      response.on("aborted", () => fail(new Error("download aborted for " + url)));
      response.on("error", fail);
      out.on("error", fail);
      out.on("finish", () => out.close((error) => done(error || null)));
      response.pipe(out);
    });
    request.setTimeout(DOWNLOAD_TIMEOUT_MS, () => request.destroy(new Error("download timed out for " + url)));
    request.on("error", done);
  });
}

async function ensureJar() {
  if (process.env.FXPILOT_JAR) {
    return process.env.FXPILOT_JAR;
  }
  const jar = path.join(dataDir(), FILE);
  if (fs.existsSync(jar) && sha256(jar) === SHA256) {
    return jar;
  }
  const temp = jar + ".download-" + process.pid + "-" + crypto.randomBytes(6).toString("hex");
  console.error("[fxpilot] downloading " + FILE + " from Maven Central ...");
  try {
    await download(URL, temp, 5);
    const actual = sha256(temp);
    if (actual !== SHA256) {
      throw new Error("SHA-256 mismatch for " + URL + ": expected " + SHA256 + ", got " + actual);
    }
    fs.renameSync(temp, jar);
  } catch (error) {
    fs.rmSync(temp, { force: true });
    throw error;
  }
  return jar;
}

function start(jar) {
  const child = spawn(java, ["-jar", jar], { stdio: "inherit", windowsHide: true });
  child.on("error", (error) => {
    if (error.code === "ENOENT") {
      console.error("[fxpilot] cannot start '" + java + "'. Install Java 11 or newer, put java on PATH, " +
        "or set the Java executable in the FxPilot plugin settings.");
    } else {
      console.error("[fxpilot] cannot start Java: " + error.message);
    }
    process.exit(1);
  });
  for (const signal of ["SIGINT", "SIGTERM"]) {
    process.on(signal, () => {
      try {
        child.kill(signal);
      } catch (ignored) {
        // already gone
      }
    });
  }
  child.on("exit", (code, signal) => {
    process.exit(code === null ? (signal ? 1 : 0) : code);
  });
}

ensureJar()
  .then(start)
  .catch((error) => {
    console.error("[fxpilot] " + error.message);
    process.exit(1);
  });
