import { existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";

// docs/ lives at the public repo root, and at public/docs in the private repo: the site reads the same Markdown either way.
const docs = fileURLToPath(new URL(existsSync(new URL("../docs/02-features.md", import.meta.url)) ? "../docs" : "../public/docs", import.meta.url));

// Relative base: the page works from any path (GitHub Pages project site) and at the Pages root.
export default defineConfig({ base: "./", resolve: { alias: { "@docs": docs } } });
