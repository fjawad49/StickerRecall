// Starts the Android emulator, waits for it to boot, selects the StickerRecall keyboard and opens the app.
//
//   npm run emulator                     uses the first emulator (AVD) in the list
//   npm run emulator -- Small_Phone_API_35
//   npm run emulator -- --cold           full restart, ignoring the saved state (if it gets stuck on a black screen)
//
// Needs the Android SDK (ANDROID_HOME, or the default %LOCALAPPDATA%\Android\Sdk on Windows).
import { execFileSync, spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const exe = (name: string) => (process.platform === "win32" ? `${name}.exe` : name);
const sdk =
  process.env.ANDROID_HOME ??
  process.env.ANDROID_SDK_ROOT ??
  (process.platform === "win32"
    ? path.join(process.env.LOCALAPPDATA ?? "", "Android", "Sdk")
    : process.platform === "darwin"
      ? path.join(os.homedir(), "Library", "Android", "sdk")
      : path.join(os.homedir(), "Android", "Sdk"));
const emulator = path.join(sdk, "emulator", exe("emulator"));
const adb = path.join(sdk, "platform-tools", exe("adb"));
if (!fs.existsSync(emulator) || !fs.existsSync(adb)) {
  console.error(`Android SDK not found at ${sdk}. Set ANDROID_HOME to your SDK folder.`);
  process.exit(1);
}

const PKG = "io.github.fjawad49.stickerrecall";
const IME = `${PKG}/.StickerKeyboardService`;
const args = process.argv.slice(2);
const cold = args.includes("--cold");

const run = (cmd: string, a: string[]) => {
  try {
    return execFileSync(cmd, a, { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim();
  } catch {
    return "";
  }
};
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

const avds = run(emulator, ["-list-avds"]).split(/\r?\n/).filter((l) => l && !l.includes("|"));
const avd = args.find((a) => !a.startsWith("--")) ?? avds[0];
if (!avd) {
  console.error("No emulator found. Create one in Android Studio > Device Manager.");
  process.exit(1);
}

const emulators = () => run(adb, ["devices"]).split(/\r?\n/).filter((l) => l.startsWith("emulator-")).map((l) => l.split(/\s/)[0]);
const before = emulators();
let serial: string | undefined;
if (before.length) {
  serial = before[0];
  console.log(`An emulator is already running (${serial}).`);
} else {
  console.log(`Starting ${avd}${cold ? " (full restart)" : ""}...`);
  const flags = ["-avd", avd, "-no-boot-anim"];
  if (cold) flags.push("-no-snapshot-load");
  // detached, so the emulator keeps running after this script ends
  spawn(emulator, flags, { detached: true, stdio: "ignore" }).unref();
}

// wait for the (new) emulator to show up and fully boot (up to 4 minutes)
process.stdout.write("Waiting for it to boot");
const start = Date.now();
const timedOut = () => {
  console.log("\nStill not booted after 4 minutes. Close the emulator and try: npm run emulator -- --cold");
  process.exit(1);
};
while (!serial) {
  if (Date.now() - start > 240_000) timedOut();
  serial = emulators().find((s) => !before.includes(s));
  process.stdout.write(".");
  await sleep(3000);
}
const adbS = (a: string[]) => run(adb, ["-s", serial!, ...a]);
while (adbS(["shell", "getprop", "sys.boot_completed"]) !== "1") {
  if (Date.now() - start > 240_000) timedOut();
  process.stdout.write(".");
  await sleep(3000);
}
console.log(` booted (${serial}).`);
await sleep(3000); // let the package manager settle

if (!adbS(["shell", "pm", "list", "packages", PKG]).includes(PKG)) {
  // install the app if it has been built already
  const apk = path.join(import.meta.dirname, "..", "android", "app", "build", "outputs", "apk", "debug", "app-debug.apk");
  if (!fs.existsSync(apk)) {
    console.log("StickerRecall isn't installed and isn't built yet. Build it first (see README > Android keyboard).");
    process.exit(0);
  }
  console.log("Installing StickerRecall...");
  adbS(["install", "-r", apk]);
}
adbS(["shell", "ime", "enable", IME]);
adbS(["shell", "ime", "set", IME]);
adbS(["shell", "am", "start", "-n", `${PKG}/.MainActivity`]);
console.log("StickerRecall keyboard selected and the app is open.");
