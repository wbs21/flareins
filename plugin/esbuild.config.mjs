import esbuild from "esbuild";
import fs from "node:fs";
import { execFileSync } from "node:child_process";

const watch = process.argv.includes("--watch");
const version = JSON.parse(fs.readFileSync("manifest.json", "utf8")).version;
const bundleName = `flareins-vault-${version}.zip`;

/** @type {import("esbuild").BuildOptions} */
const options = {
  entryPoints: ["main.ts"],
  bundle: true,
  external: ["obsidian", "electron", "@codemirror/*", "@lezer/*"],
  format: "cjs",
  target: "es2022",
  outfile: "main.js",
  logLevel: "info",
  sourcemap: false,
  platform: "node",
};

if (watch) {
  const ctx = await esbuild.context(options);
  await ctx.watch();
  console.log("watching…");
} else {
  await esbuild.build(options);
  fs.mkdirSync("dist", { recursive: true });
  await esbuild.build({ ...options, outfile: "dist/main.js" });
  for (const file of ["manifest.json", "versions.json", "styles.css"]) {
    if (fs.existsSync(file)) fs.copyFileSync(file, `dist/${file}`);
  }
  // The bundle is platform-neutral; Obsidian loads the same files everywhere.
  const readme = fs.existsSync("README-INSTALL.txt")
    ? "README-INSTALL.txt"
    : "README-INSTALL-WINDOWS.txt";
  fs.copyFileSync(readme, "dist/README-INSTALL.txt");
  if (process.platform === "win32") {
    execFileSync("powershell.exe", [
      "-NoProfile",
      "-Command",
      `Compress-Archive -Path main.js,manifest.json,versions.json,styles.css,README-INSTALL.txt -DestinationPath ../${bundleName} -Force`,
    ], { cwd: "dist", stdio: "inherit" });
  } else {
    execFileSync("zip", [
      "-q",
      "-j",
      "-FS",
      `../${bundleName}`,
      "main.js",
      "manifest.json",
      "versions.json",
      "styles.css",
      "README-INSTALL.txt",
    ], { cwd: "dist", stdio: "inherit" });
  }
}
