import { expect, test } from "vitest";
import { apkDownloads } from "./downloads";

test("apkDownloads: the APK files of every release, nothing else", () => {
  const releases = [
    { assets: [{ name: "ojapp-probe-2.apk", download_count: 3 }, { name: "version.json", download_count: 7 }] },
    { assets: [{ name: "ojapp-probe-1.apk", download_count: 2 }] },
    { assets: [] },
    {}, // a release without the field
  ];
  expect(apkDownloads(releases)).toBe(5);
  expect(apkDownloads([])).toBe(0);
});

test("apkDownloads: an API error body is not a count", () => {
  expect(apkDownloads({ message: "API rate limit exceeded" })).toBeNull();
  expect(apkDownloads(null)).toBeNull();
});
