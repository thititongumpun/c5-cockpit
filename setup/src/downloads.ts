/** A GitHub Releases API list → how many times an .apk file was downloaded, all versions. Null when it is not a release list. */
export function apkDownloads(releases: unknown): number | null {
  if (!Array.isArray(releases)) return null;
  let n = 0;
  for (const r of releases as { assets?: { name?: unknown; download_count?: unknown }[] }[]) for (const a of r?.assets ?? []) if (typeof a?.name === "string" && a.name.endsWith(".apk")) n += Number(a.download_count) || 0;
  return n;
}
