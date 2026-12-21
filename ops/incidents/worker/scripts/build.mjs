import { stripTypeScriptTypes } from "node:module";
import { mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const source = join(root, "src");
const output = join(root, "build");
const modules = ["index.ts", "discord.ts", "state.ts", "security.ts", "payload.ts"];

rmSync(output, { recursive: true, force: true });
mkdirSync(join(output, "src"), { recursive: true });
for (const module of modules) {
  const sourcePath = join(source, module);
  const targetPath = join(output, "src", module.replace(/\.ts$/, ".js"));
  const javascript = stripTypeScriptTypes(readFileSync(sourcePath, "utf8"));
  mkdirSync(dirname(targetPath), { recursive: true });
  writeFileSync(targetPath, javascript
    .replace(/\.ts(["'])/g, ".js$1")
    .replace(/\.json" with \{ type: "json" \}/g, '.js"'));
}
const config = JSON.parse(readFileSync(join(root, "config.json"), "utf8"));
writeFileSync(join(output, "config.js"), `export default ${JSON.stringify(config)};\n`);
