import "server-only";

import { spawn } from "node:child_process";
import { mkdir, readdir, readFile, unlink } from "node:fs/promises";
import { setPriority, tmpdir } from "node:os";
import { join } from "node:path";

import { ffmpegCommand } from "@/lib/recordings/ffmpeg-binary";

/**
 * Seek-bar preview frames, one per THUMB_INTERVAL_SECONDS.
 *
 * Upstream allows a single connection, so thumbnails never read alongside
 * playback: the worker only runs while the session's transcode is idle, reads
 * short slices through the same local proxy, and `yieldSeekThumbs` kills it
 * (plus a short grace for the provider to free the slot) before the transcode
 * opens its next chunk.
 */
export const THUMB_INTERVAL_SECONDS = 5;
const SLICE_FRAMES = 12; // ≈60 s of source per slice
const GRACE_MS = 1000;
const STALE_MS = 3 * 60_000;
const MAX_FAILS = 3;
const ROOT = join(tmpdir(), "zende-seek-thumbs");

type State = {
  dir: string;
  total: number;
  done: Set<number>;
  focus: number;
  lastKick: number;
  pausedUntil: number;
  running: boolean;
  dead: boolean;
  killed: boolean;
  proc: ReturnType<typeof spawn> | null;
};

const g = globalThis as typeof globalThis & {
  __zendeSeekThumbs?: Map<string, State>;
};
const states = g.__zendeSeekThumbs ?? new Map<string, State>();
g.__zendeSeekThumbs = states;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const name = (idx: number) => `t-${String(idx).padStart(5, "0")}.jpg`;

/** Next index not yet generated, starting at the playback position (wraps). */
function nextMissing(s: State): number {
  for (let i = 0; i < s.total; i += 1) {
    const idx = (s.focus + i) % s.total;
    if (!s.done.has(idx)) return idx;
  }
  return -1;
}

async function harvest(s: State, start: number): Promise<number> {
  const files = (await readdir(s.dir).catch(() => [])).flatMap((f) => {
    const m = /^t-(\d{5})\.jpg$/.exec(f);
    const idx = m ? Number(m[1]) : -1;
    return idx >= start && idx < start + SLICE_FRAMES ? [idx] : [];
  });
  files.sort((a, b) => a - b);
  // A killed ffmpeg may leave its newest frame half-written.
  if (s.killed && files.length) {
    await unlink(join(s.dir, name(files.pop()!))).catch(() => undefined);
  }
  let added = 0;
  for (const idx of files) {
    if (idx < s.total && !s.done.has(idx)) {
      s.done.add(idx);
      added += 1;
    }
  }
  return added;
}

async function run(
  s: State,
  inputUrl: string,
  headers: string,
  isBusy: () => boolean,
): Promise<void> {
  await mkdir(s.dir, { recursive: true });
  let fails = 0;
  while (
    s.done.size < s.total &&
    Date.now() - s.lastKick < STALE_MS &&
    fails < MAX_FAILS
  ) {
    if (isBusy() || Date.now() < s.pausedUntil) {
      await sleep(2000);
      continue;
    }
    const idx = nextMissing(s);
    s.killed = false;
    const proc = spawn(
      ffmpegCommand(),
      [
        "-hide_banner", "-loglevel", "error", "-nostats",
        "-headers", headers,
        "-ss", String(idx * THUMB_INTERVAL_SECONDS),
        "-t", String(SLICE_FRAMES * THUMB_INTERVAL_SECONDS),
        "-skip_frame", "nokey",
        "-i", inputUrl,
        "-an", "-sn", "-dn",
        "-vf", `fps=1/${THUMB_INTERVAL_SECONDS},scale=240:-2`,
        "-frames:v", String(SLICE_FRAMES),
        "-q:v", "7",
        "-start_number", String(idx),
        join(s.dir, "t-%05d.jpg"),
      ],
      { stdio: "ignore" },
    );
    s.proc = proc;
    try {
      if (proc.pid) setPriority(proc.pid, 19);
    } catch {
      // Priority is best-effort.
    }
    await new Promise((resolve) => {
      proc.once("close", resolve);
      proc.once("error", resolve);
    });
    s.proc = null;
    const added = await harvest(s, idx);
    if (added === 0 && !s.killed) fails += 1;
    else if (added > 0) fails = 0;
  }
  // shortcut: gave up after repeated empty slices (e.g. unreadable source); retried only on a new session.
  if (fails >= MAX_FAILS) s.dead = true;
}

/** Ask for thumbnails around `focusSeconds`; starts the low-priority worker if needed. */
export function kickSeekThumbs(input: {
  sessionId: string;
  inputUrl: string;
  internalHeaders: string;
  durationSeconds: number;
  focusSeconds: number;
  isBusy: () => boolean;
}): void {
  let s = states.get(input.sessionId);
  if (!s) {
    s = {
      dir: join(ROOT, input.sessionId),
      total: Math.ceil(input.durationSeconds / THUMB_INTERVAL_SECONDS),
      done: new Set(),
      focus: 0,
      lastKick: 0,
      pausedUntil: 0,
      running: false,
      dead: false,
      killed: false,
      proc: null,
    };
    states.set(input.sessionId, s);
  }
  s.focus = Math.floor(input.focusSeconds / THUMB_INTERVAL_SECONDS) % s.total;
  s.lastKick = Date.now();
  if (s.running || s.dead) return;
  s.running = true;
  void run(s, input.inputUrl, input.internalHeaders, input.isBusy)
    .catch(() => undefined)
    .finally(() => {
      s.running = false;
    });
}

/** Free the upstream slot for playback: stop the worker and let the provider release it. */
export async function yieldSeekThumbs(sessionId: string): Promise<void> {
  const s = states.get(sessionId);
  if (!s) return;
  s.pausedUntil = Date.now() + 5000;
  const proc = s.proc;
  if (!proc) return;
  s.killed = true;
  proc.kill("SIGTERM");
  await sleep(GRACE_MS);
}

export async function readSeekThumb(
  sessionId: string,
  index: number,
): Promise<Buffer | null> {
  const s = states.get(sessionId);
  if (!s || !s.done.has(index)) return null;
  return readFile(join(s.dir, name(index))).catch(() => null);
}
