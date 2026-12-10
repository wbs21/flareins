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
if (!versions || typeof versions !== "object" || Array.isArray(versions)) {
  throw new Error("versions.json must be an object mapping plugin versions to minAppVersion");
}
versions[version] = manifest.minAppVersion;
const sorted = Object.fromEntries(
  Object.keys(versions)
    .sort((left, right) => {
      const a = left.split(".").map(Number);
      const b = right.split(".").map(Number);
      for (let index = 0; index < 3; index++) {
        if ((a[index] || 0) !== (b[index] || 0)) return (a[index] || 0) - (b[index] || 0);
      }
      return 0;
    })
    .map((key) => [key, versions[key]])
);
fs.writeFileSync("versions.json", `${JSON.stringify(sorted, null, 2)}\n`);
