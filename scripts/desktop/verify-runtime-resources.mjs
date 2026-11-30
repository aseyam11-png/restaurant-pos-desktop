import { existsSync, readFileSync, statSync } from "node:fs";
import { join, resolve } from "node:path";

const root = process.cwd();
const configPath = join(root, "apps/desktop/src-tauri/tauri.conf.json");
const config = JSON.parse(readFileSync(configPath, "utf8"));
const resources = config.bundle?.resources;
const rustLauncher = readFileSync(join(root, "apps/desktop/src-tauri/src/main.rs"), "utf8");
const apiConfig = readFileSync(join(root, "services/local-api/src/main/resources/application.yml"), "utf8");

if (!rustLauncher.includes('.env("POS_LOCAL_TOKEN", token)')) {
  throw new Error("Tauri must pass the local API token using the POS_LOCAL_TOKEN environment variable.");
}
if (!apiConfig.includes("${POS_LOCAL_TOKEN:}")) {
  throw new Error("Spring Boot must resolve the local API token from POS_LOCAL_TOKEN.");
}


if (!resources || Array.isArray(resources)) {
  throw new Error("Tauri bundle.resources must map source paths to stable resource destinations.");
}

const expectedResources = {
  "../resources/restaurant-pos-local-api.jar": "restaurant-pos-local-api.jar",
  "../resources/jre/": "jre/",
};

for (const [source, destination] of Object.entries(expectedResources)) {
  if (resources[source] !== destination) {
    throw new Error(`Unexpected Tauri resource mapping for ${source}; expected ${destination}.`);
  }
}

const apiJar = resolve(root, "apps/desktop/resources/restaurant-pos-local-api.jar");
const javaExecutable = process.platform === "win32" ? "java.exe" : "java";
const javaBinary = resolve(root, "apps/desktop/resources/jre/bin", javaExecutable);

for (const file of [apiJar, javaBinary]) {
  if (!existsSync(file) || !statSync(file).isFile() || statSync(file).size === 0) {
    throw new Error(`Required desktop runtime resource is missing or empty: ${file}`);
  }
}

console.log("Desktop bundle resources are present and mapped to stable runtime paths.");
console.log(`Local API JAR: ${(statSync(apiJar).size / 1024 / 1024).toFixed(1)} MiB`);
console.log(`Bundled Java executable: ${(statSync(javaBinary).size / 1024 / 1024).toFixed(1)} MiB`);
