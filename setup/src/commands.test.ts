import { describe, expect, it } from "vitest";
import { ACCOUNTS_CMD, accountTypes, ownerBlockedByAccount, GRANTS, INSTALL_CMD, MICROG_PATH_CMD, MICROG_PKG, OWNER_SET_CMD, OWNER_STATE_CMD, grantsFor, installSucceeded, isAllowed, isPushAllowed, parseDumpsys, parseOwner, sha256Hex, CHECKS } from "./commands";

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
  const block = (pkg: string) => `Current Device Policy Manager state:\n  Device Owner:\n    admin=ComponentInfo{${pkg}/x.Admin}\n    package=${pkg}\n`;
  it("distinguishes an eligible car, C5, a conflicting owner, and unknown output", () => {
    expect(parseOwner(block("app.ojapp"))).toBe("c5");
    expect(parseOwner(block("com.example.other"))).toBe("other");
    expect(parseOwner("Current Device Policy Manager state:\n  Enabled Device Admins (User 0):\n")).toBe("none");
    expect(parseOwner("Current Device Policy Manager state:\n  Profile Owner (User 10):\n    package=com.example.other")).toBe("other");
    expect(parseOwner("Current Device Policy Manager state:\n  Device Owner:\n    admin=unknown\n  Profile Owner (User 10):\n    package=app.ojapp")).toBe("unknown");
    expect(parseOwner("Permission Denial: can't dump device_policy")).toBe("unknown");
  });
});

describe("device owner refused", () => {
  it("reads Android's account refusal and shows account types without names", () => {
    expect(isAllowed(ACCOUNTS_CMD)).toBe(true);
    expect(ownerBlockedByAccount("java.lang.IllegalStateException: Not allowed to set the device owner because there are already some accounts on the device")).toBe(true);
    expect(ownerBlockedByAccount("Success: Device owner set to package app.ojapp")).toBe(false);
    expect(accountTypes("  Accounts: 2\n    Account {name=driver one, type=com.google}\n    Account {name=a, b, type=com.google}\n    Account {name=car, type=com.desay.account}\n")).toEqual(["com.google", "com.desay.account"]);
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

describe("grant checks", () => {
  const by = (cmd: string, microg = false) => CHECKS.filter((c) => c.cmd === cmd && !!c.microg === microg);
  it("every check command is on the allow-list", () => {
    for (const c of CHECKS) expect(isAllowed(c.cmd)).toBe(true);
  });
  // answers copied from the Android 11 emulator (car30), 2026-12-14, before and after the grants ran
  it("reads settings, appops and dumpsys answers", () => {
    const [listener] = by("settings get secure enabled_notification_listeners"), [a11y] = by("settings get secure enabled_accessibility_services");
    expect(listener.ok("com.google.android.apps.nexuslauncher/com.android.launcher3.notification.NotificationListener")).toBe(false);
    expect(listener.ok("app.ojapp/app.ojapp.NotifProbeService:com.google.android.apps.nexuslauncher/com.android.launcher3.notification.NotificationListener")).toBe(true);
    expect(a11y.ok("null")).toBe(false);
    expect(a11y.ok("app.ojapp/app.ojapp.LauncherTapService")).toBe(true);
    const [overlay] = by("appops get app.ojapp SYSTEM_ALERT_WINDOW"), [inst] = by("appops get app.ojapp REQUEST_INSTALL_PACKAGES");
    expect(overlay.ok("SYSTEM_ALERT_WINDOW: default; time=+23s181ms ago; rejectTime=+23s183ms ago; duration=+22s757ms")).toBe(false);
    expect(overlay.ok("SYSTEM_ALERT_WINDOW: allow; time=+289ms ago; rejectTime=+24s529ms ago (running)")).toBe(true);
    expect(inst.ok("REQUEST_INSTALL_PACKAGES: default")).toBe(false);
    expect(inst.ok("REQUEST_INSTALL_PACKAGES: allow")).toBe(true);
    const req = "    requested permissions:\n      android.permission.ACCESS_FINE_LOCATION\n      android.permission.WRITE_SECURE_SETTINGS\n    install permissions:\n";
    const before = req + "      runtime permissions:\n        android.permission.ACCESS_FINE_LOCATION: granted=false, flags=[ USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]";
    const after = req + "      android.permission.WRITE_SECURE_SETTINGS: granted=true\n      runtime permissions:\n        android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]";
    const [loc, secure] = by("dumpsys package app.ojapp"), [microg] = by("dumpsys package app.morphe.android.gms", true);
    expect([loc.ok(before), secure.ok(before), microg.ok(before)]).toEqual([false, false, false]);
    expect([loc.ok(after), secure.ok(after), microg.ok(after)]).toEqual([true, true, true]);
  });
});
