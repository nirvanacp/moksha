import { spawnSync } from "node:child_process";
import { access, mkdir, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { checkLayout, root } from "../../tools/workspace.mjs";

checkLayout({ requireApplets: false });

// Subprocesses use argument arrays; a build never installs dependencies.
function run(executable, args, env = {}, capture = false) {
  const result = spawnSync(executable, args, {
    cwd: root, env: { ...process.env, ...env }, shell: false,
    stdio: capture ? "pipe" : "inherit", encoding: "utf8",
  });
  if (result.error) throw new Error(`Cannot run ${executable}: ${result.error.message}`);
  if (result.status !== 0) throw new Error(`${executable} ${args.join(" ")} failed (${result.status}). ${capture ? result.stderr : ""}`);
  return capture ? result.stdout.trim() : "";
}

const options = new Map();
for (let i = 2; i < process.argv.length; i += 2) {
  const key = process.argv[i];
  if (!["--stage", "--variant", "--cargo", "--sdk", "--manifest"].includes(key) || process.argv[i + 1] === undefined) {
    throw new Error(`Unknown or incomplete build option: ${key}`);
  }
  options.set(key, process.argv[i + 1]);
}
const stage = options.get("--stage") ?? "all";
const variant = options.get("--variant") ?? "debug";
if (!["check", "assets", "native", "local", "all"].includes(stage) || !["debug", "release", "developer"].includes(variant)) {
  throw new Error("Use --stage check|assets|native|local|all and --variant debug|release|developer");
}
// The developer variant is the release build that Android marks debuggable for applet builders:
// it adds the local example to the release selection and uses the optimized native library.
const published = variant !== "debug";
const cargo = options.get("--cargo") || "cargo";
const sdk = options.get("--sdk") || process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT;
const generated = path.join(root, "apps/manager/build/generated/moksha", variant);
// The manifest overlay with the drawer aliases; Gradle passes the location AGP chose.
const manifestOverlay = path.resolve(options.get("--manifest") ?? path.join(generated, "manifest", "AndroidManifest.xml"));
// Release and developer builds share one optimized Cargo build.
const env = { CARGO_TARGET_DIR: path.join(root, "target/moksha", published ? "release" : "debug", "cargo") };

async function requireFile(filename, message) {
  try { await access(filename); } catch { throw new Error(message); }
}

// Builds the local SDK packages: the contracts, then the SDK that applets bundle.
async function check() {
  if (process.versions.node !== "24.15.0") throw new Error("Use Node 24.15.0: nvm install && nvm use, or set moksha.node in android/local.properties");
  for (const dependency of ["typescript", "esbuild"]) {
    await requireFile(path.join(root, "node_modules", dependency, "package.json"), `Missing the framework's npm dependencies. Run npm ci in ${root}.`);
  }
  run(process.execPath, [path.join(root, "packages/cli/build.mjs")]);
}

// Older builds generated launcher aliases and hosted bundles here. Never package stale output.
async function assets() {
  for (const name of ["assets", "res"]) {
    const dir = path.join(generated, name);
    await rm(dir, { recursive: true, force: true });
    await mkdir(dir, { recursive: true });
  }
  await mkdir(path.dirname(manifestOverlay), { recursive: true });
  await writeFile(manifestOverlay, "<manifest><application /></manifest>\n");
}

async function native() {
  await requireFile(path.join(root, "Cargo.lock"), "Missing Cargo.lock");
  const version = run(cargo, ["--version"], {}, true);
  if (!version.startsWith("cargo 1.94.0 ")) throw new Error(`Expected Cargo 1.94.0, got ${version}`);
  if (!sdk) throw new Error("Set sdk.dir in android/local.properties or ANDROID_HOME to the Android SDK directory.");
  const ndk = path.join(sdk, "ndk/28.2.13676358");
  await requireFile(path.join(ndk, "source.properties"), `Install NDK 28.2.13676358 with SDK Manager at ${ndk}`);
  let ndkVersion;
  try { ndkVersion = run(cargo, ["ndk", "--version"], {}, true); }
  catch (error) { throw new Error(`${error.message}\nRun cargo install cargo-ndk --version 4.1.2 --locked and ensure Cargo's bin directory is available.`); }
  if (ndkVersion !== "cargo-ndk 4.1.2") throw new Error(`Expected cargo-ndk 4.1.2, got ${ndkVersion}. Run cargo install cargo-ndk --version 4.1.2 --locked.`);
  const local = stage === "local";
  const library = local ? "libmoksha_local.so" : "libmoksha_host.so";
  const output = path.join(root, local ? "runtime/android/providers/shared" : "runtime/android/session",
    "build/generated/moksha", variant, "jniLibs");
  // Start empty so libraries from earlier builds never reach the APK.
  await rm(output, { recursive: true, force: true });
  await mkdir(output, { recursive: true });
  run(cargo, ["ndk", "-t", "arm64-v8a", "-t", "x86_64", "--platform", "26", "-o", output,
    "build", "--locked", "-p", local ? "moksha-local-android" : "moksha-host-android", ...(published ? ["--release"] : [])],
  { ...env, ANDROID_NDK_HOME: ndk, ANDROID_HOME: sdk });
  for (const abi of ["arm64-v8a", "x86_64"]) {
    await requireFile(path.join(output, abi, library), `Native build did not produce ${abi}/${library}`);
  }
}

try {
  if (stage !== "native" && stage !== "local") await check();
  if (stage === "assets" || stage === "all") await assets();
  if (stage === "native" || stage === "local" || stage === "all") await native();
  console.log(`Moksha ${variant} ${stage} build passed. Build output is ready for device qualification.`);
} catch (error) {
  console.error(`Moksha build failed: ${error.message}`);
  process.exitCode = 1;
}
