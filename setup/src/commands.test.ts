import { describe, expect, it } from "vitest";
import { GRANTS, INSTALL_CMD, MICROG_PATH_CMD, MICROG_PKG, OWNER_SET_CMD, OWNER_STATE_CMD, grantsFor, installSucceeded, isAllowed, isPushAllowed, parseDumpsys, parseOwner, sha256Hex } from "./commands";

describe("isAllowed", () => {
  it("rejects anything outside the list", () => {
    expect(isAllowed("pm uninstall com.example.jaecooapp")).toBe(false);
    expect(isAllowed("settings put global x 1")).toBe(false);
    expect(isAllowed(INSTALL_CMD + " ; id")).toBe(false);
  });
  it("accepts every grant and the install command", () => {
    for (const g of GRANTS) expect(isAllowed(g)).toBe(true);
    expect(isAllowed(INSTALL_CMD)).toBe(true);
    expect(isAllowed(MICROG_PATH_CMD)).toBe(true);
    expect(GRANTS.length).toBe(16);
  });
  it("skips microG grants when microG is not installed", () => {
    expect(grantsFor(true).length).toBe(16);
    expect(grantsFor(false).length).toBe(13);
    expect(grantsFor(false).some((g) => g.includes(MICROG_PKG))).toBe(false);
    expect(grantsFor(true).filter((g) => g.includes(MICROG_PKG)).length).toBe(3);
  });
  it("pushes only to the two tmp paths", () => {
    expect(isPushAllowed("/data/local/tmp/ojs.dex")).toBe(true);
    expect(isPushAllowed("/sdcard/x")).toBe(false);
  });
});

describe("device owner (plan 112)", () => {
  it("allows only the app's own set command", () => {
    expect(isAllowed(OWNER_STATE_CMD)).toBe(true);
    expect(isAllowed(OWNER_SET_CMD)).toBe(true);
    expect(isAllowed("dpm set-device-owner com.example.jaecooapp/.JaecooDeviceAdminReceiver")).toBe(false);
    expect(GRANTS.includes(OWNER_SET_CMD)).toBe(false);
  });
  // shape assumed, replace with real output from the rehearsal (plan 112 A7)
  const block = (pkg: string) => `Device Owner:\n  admin=ComponentInfo{${pkg}/x.Admin}\n  name=Admin\n  package=${pkg}\n`;
  it("parseOwner", () => {
    expect(parseOwner("Some header\n" + block("app.ojapp"))).toBe("app.ojapp");
    expect(parseOwner(block("com.example.jaecooapp"))).toBe("com.example.jaecooapp");
    expect(parseOwner("Current Device Policy Manager state:\n  Enabled Device Admins (User 0):\n")).toBeNull();
  });
});

describe("public build", () => {
  it("drops the owner-only commands", () => {
    expect(isAllowed(OWNER_SET_CMD, true)).toBe(false);
    expect(isAllowed(OWNER_STATE_CMD, true)).toBe(false);
    expect(isAllowed(OWNER_SET_CMD, false)).toBe(true);
    for (const g of GRANTS) { expect(isAllowed(g, true)).toBe(true); expect(isAllowed(g, false)).toBe(true); }
  });
});

describe("sha256Hex", () => {
  it("abc", async () => {
    expect(await sha256Hex(new TextEncoder().encode("abc"))).toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  });
});

describe("install check", () => {
  const out = "  versionCode=100 minSdk=30\n  versionName=0.1.100\n  lastUpdateTime=2026-12-01 08:20:00\n";
  it("parses dumpsys", () => {
    expect(parseDumpsys(out)).toEqual({ versionCode: 100, versionName: "0.1.100", lastUpdateTime: "2026-12-01 08:20:00" });
    expect(parseDumpsys("Unable to find package")).toBeNull();
  });
  it("same-version reinstall needs a newer lastUpdateTime", () => {
    const a = { versionCode: 100, versionName: "x", lastUpdateTime: "t1" };
    expect(installSucceeded(a, a, 100)).toBe(false);
    expect(installSucceeded(a, { ...a, lastUpdateTime: "t2" }, 100)).toBe(true);
    expect(installSucceeded(null, a, 100)).toBe(true);
    expect(installSucceeded(a, { ...a, lastUpdateTime: "t2" }, 101)).toBe(false);
  });
});
