// Source of truth: tools/install.sh (the `if adb ... pm path app.ojapp` block). Change both in the same commit.
export const MICROG_PKG = "app.morphe.android.gms";
export const MICROG_PATH_CMD = `pm path ${MICROG_PKG}`;

export const GRANTS: string[] = [
  "cmd notification allow_listener app.ojapp/app.ojapp.NotifProbeService",
  "appops set app.ojapp SYSTEM_ALERT_WINDOW allow",
  "appops set app.ojapp REQUEST_INSTALL_PACKAGES allow",
  "appops set app.ojapp GET_USAGE_STATS allow",
  "pm grant app.ojapp android.permission.PACKAGE_USAGE_STATS",
  "pm grant app.ojapp android.permission.ACCESS_FINE_LOCATION",
  "pm grant app.ojapp android.permission.ACCESS_BACKGROUND_LOCATION",
  "pm grant app.ojapp android.permission.READ_LOGS",
  "pm grant app.ojapp android.permission.DUMP",
  "pm grant app.ojapp android.permission.WRITE_SECURE_SETTINGS",
  "cmd wifi network-suggestions-set-user-approved app.ojapp yes",
  'c=$(settings get secure enabled_accessibility_services); case "$c" in *app.ojapp/*) ;; null|"") settings put secure enabled_accessibility_services app.ojapp/app.ojapp.LauncherTapService ;; *) settings put secure enabled_accessibility_services "$c:app.ojapp/app.ojapp.LauncherTapService" ;; esac; settings put secure accessibility_enabled 1',
  `pm grant ${MICROG_PKG} android.permission.ACCESS_FINE_LOCATION`,
  `pm grant ${MICROG_PKG} android.permission.ACCESS_COARSE_LOCATION`,
  `pm grant ${MICROG_PKG} android.permission.ACCESS_BACKGROUND_LOCATION`,
  "am start -n app.ojapp/.MainActivity",
];

/** Grants to run: skips the microG location grants quietly when microG is not installed (plan 106). */
export const grantsFor = (hasMicrog: boolean): string[] =>
  hasMicrog ? GRANTS : GRANTS.filter((g) => !g.includes(MICROG_PKG));

export const DEX_PATH = "/data/local/tmp/ojs.dex";
export const APK_PATH = "/data/local/tmp/ojapp.apk";
export const INSTALL_CMD = `CLASSPATH=${DEX_PATH} app_process /system/bin app.ojapp.setup.SessionInstall ${APK_PATH}`;
export const CLEANUP_CMD = `rm -f ${DEX_PATH} ${APK_PATH}`;
export const DUMPSYS_CMD = "dumpsys package app.ojapp";

/** Read-only proof that the grants a new user cannot live without took effect: a grant command that returns no error proves nothing. */
export const MICROG_DUMPSYS_CMD = `dumpsys package ${MICROG_PKG}`;
const granted = (perm: string) => (out: string) => out.includes(`android.permission.${perm}: granted=true`);
const allowed = (op: string) => (out: string) => out.includes(`${op}: allow`);
export type Check = { th: string; en: string; cmd: string; ok: (out: string) => boolean; microg?: true };
export const CHECKS: Check[] = [
  { th: "อ่านการแจ้งเตือน (การ์ดเลี้ยวบนหน้าปัด)", en: "Notification access (turn card on the driver's screen)", cmd: "settings get secure enabled_notification_listeners", ok: (o) => o.includes("app.ojapp/") },
  { th: "แสดงทับแอปอื่น (แผนที่หน้าปัด, วงทางลัด)", en: "Draw over other apps (gauge map, bubble)", cmd: "appops get app.ojapp SYSTEM_ALERT_WINDOW", ok: allowed("SYSTEM_ALERT_WINDOW") },
  { th: "ติดตั้งและอัปเดตแอป (ร้าน C5, อัปเดตเอง)", en: "Install and update apps (C5 Store, self-update)", cmd: "appops get app.ojapp REQUEST_INSTALL_PACKAGES", ok: allowed("REQUEST_INSTALL_PACKAGES") },
  { th: "บริการช่วยเหลือ (ปุ่มแผนที่บนหน้าหลักรถ)", en: "Accessibility service (map buttons on the car's home screen)", cmd: "settings get secure enabled_accessibility_services", ok: (o) => o.includes("app.ojapp/") },
  { th: "ตำแหน่ง", en: "Location", cmd: DUMPSYS_CMD, ok: granted("ACCESS_FINE_LOCATION") },
  { th: "ตั้งค่าระบบ (หน้าต่างลอย)", en: "System settings (floating windows)", cmd: DUMPSYS_CMD, ok: granted("WRITE_SECURE_SETTINGS") },
  { th: "ตำแหน่งของ microG (Google Maps หาตำแหน่ง)", en: "microG location (Google Maps finds the car)", cmd: MICROG_DUMPSYS_CMD, ok: granted("ACCESS_FINE_LOCATION"), microg: true },
];

// plan 112: Device Owner. Not part of GRANTS: it is a one-time, opt-in step with its own button.
export const OWNER_STATE_CMD = "dumpsys device_policy";
export const OWNER_SET_CMD = "dpm set-device-owner app.ojapp/.DoAdmin";

type OwnerState = "c5" | "other" | "none" | "unknown";

/** An unrecognizable policy dump cannot establish that provisioning is safe. */
export function parseOwner(out: string): OwnerState {
  const lines = out.split(/\r?\n/);
  const owner = lines.findIndex((line) => /^\s*Device Owner:\s*$/.test(line));
  if (owner >= 0) {
    const indent = lines[owner].search(/\S/);
    for (const line of lines.slice(owner + 1)) {
      if (!line.trim()) continue;
      if (line.search(/\S/) <= indent) break;
      const pkg = /^\s*package=([A-Za-z0-9_.]+)\s*$/.exec(line)?.[1];
      if (pkg) return pkg === "app.ojapp" ? "c5" : "other";
    }
    return "unknown";
  }
  if (lines.some((line) => /^\s*Profile Owner(?: \(User \d+\))?:\s*$/.test(line))) return "other";
  return lines.some((line) => /^Current Device Policy Manager state:\s*$/.test(line)) ? "none" : "unknown";
}

/** Android's refusal when an account (the Google sign-in in microG counts) is already on the car. */
export const ownerBlockedByAccount = (out: string): boolean => out.includes("already some accounts");
export const ACCOUNTS_CMD = "dumpsys account";
/** Account types only: the names are e-mail addresses and owners paste this log into chats. */
export const accountTypes = (out: string): string[] => [...new Set([...out.matchAll(/Account \{name=[^\r\n]*, type=([\w.]+)\}/g)].map((m) => m[1]))];

const ALLOWED = new Set([...GRANTS, ...CHECKS.map((c) => c.cmd),INSTALL_CMD, CLEANUP_CMD, DUMPSYS_CMD, "pm path app.ojapp", MICROG_PATH_CMD, "getprop ro.product.model", OWNER_STATE_CMD, OWNER_SET_CMD, ACCOUNTS_CMD]);
const PUSH_ALLOWED = new Set<string>([DEX_PATH, APK_PATH]);

export const isAllowed = (cmd: string): boolean => ALLOWED.has(cmd);
export const isPushAllowed = (path: string): boolean => PUSH_ALLOWED.has(path);

export async function sha256Hex(buf: ArrayBuffer | Uint8Array): Promise<string> {
  const d = await crypto.subtle.digest("SHA-256", buf as BufferSource);
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export interface Installed {
  versionCode: number;
  versionName: string;
  lastUpdateTime: string;
}

/** Reads `dumpsys package app.ojapp`; null when the package is not there. */
export function parseDumpsys(out: string): Installed | null {
  const code = /versionCode=(\d+)/.exec(out);
  if (!code) return null;
  return {
    versionCode: Number(code[1]),
    versionName: /versionName=(\S+)/.exec(out)?.[1] ?? "",
    lastUpdateTime: /lastUpdateTime=([^\r\n]+)/.exec(out)?.[1]?.trim() ?? "",
  };
}

/** The installer never proves success (it prints STATUS=COMMITTED): decide from dumpsys before / after. */
export function installSucceeded(before: Installed | null, now: Installed | null, target: number): boolean {
  if (!now) return false;
  return now.versionCode >= target && (!before || now.lastUpdateTime !== before.lastUpdateTime || now.versionCode > before.versionCode);
}
