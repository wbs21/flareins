import fs from "node:fs";

const packageJson = JSON.parse(fs.readFileSync("package.json", "utf8"));
const version = packageJson.version;
if (typeof version !== "string" || !version) {
  throw new Error("package.json has no version");
}

const manifest = JSON.parse(fs.readFileSync("manifest.json", "utf8"));
manifest.version = version;
fs.writeFileSync("manifest.json", `${JSON.stringify(manifest, null, 2)}\n`);

const versions = JSON.parse(fs.readFileSync("versions.json", "utf8"));
const entry = {
  id: manifest.id,
  version,
  minAppVersion: manifest.minAppVersion,
};
const next = versions.filter((item) => item.version !== version);
next.push(entry);
fs.writeFileSync("versions.json", `${JSON.stringify(next)}\n`);
