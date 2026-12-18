import { NextResponse } from "next/server";

import { createServerLogger } from "@/core/logging/server";
import { touchSession } from "@/lib/stream/stream-session-store";
import { authorizeStreamSession } from "@/lib/stream/stream-session-auth";
import { hashStreamUrl } from "@/lib/health/url-hash";
import { findViewingPositionForUrl } from "@/lib/watch/viewing-history-store";
import {
  inferPlaybackModeFromUrl,
  progressivePlaybackExtension,
} from "@/lib/stream/playback-url";
import { cleanMediaDisplayTitle } from "@/lib/channel/channel-label";
import {
  clientSafePlaybackMeta,
  materializeNeighborWatchIds,
  persistSessionPlaybackMeta,
} from "@/lib/playback/neighbor-watch-sessions";
import { resolvePlaybackAudioTracks } from "@/lib/playback/audio-tracks";
import { attachIntroToPlaybackMeta } from "@/lib/playback/resolve-duration";

export const runtime = "nodejs";
const log = createServerLogger("api.stream.session.meta");

/** Client-safe playback metadata. Provider URLs and credentials must never be serialized. */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  const started = Date.now();
  const session = await touchSession(id);
  if (!session) {
    log.warn("Session metadata requested for missing/expired session", { sessionId: id });
    return NextResponse.json({ error: "Unknown or expired session." }, { status: 404 });
  }

  const authorizationFailure = await authorizeStreamSession(request, session, id);
  if (authorizationFailure) return authorizationFailure;

  let meta = session.meta;
  let metaDirty = false;

  const needsMaterialize =
    meta.contentKind === "episode" &&
    ((Boolean(meta.previous?.playUrl) && !meta.previous?.watchId) ||
      (Boolean(meta.next?.playUrl) && !meta.next?.watchId));
  if (needsMaterialize) {
    meta = await materializeNeighborWatchIds(meta, {
      ownerUserId: session.ownerUserId ?? undefined,
      proxyConfig: session.proxyConfig ?? undefined,
      logo: session.logo,
      group: session.group,
    });
    metaDirty = true;
  }

  if (meta.intro === undefined && meta.contentKind !== "live") {
    const withIntro = await attachIntroToPlaybackMeta(meta);
    if (withIntro.intro !== undefined) {
      meta = withIntro;
      metaDirty = true;
    }
  }

  if (
    meta.contentKind !== "live" &&
    (!meta.audioTracks ||
      meta.audioTracks.length <= 1 ||
      meta.audioTracks.every((t) =>
        /^(?:audio\s*)?track\s*\d+$/i.test((t.label ?? "").trim()),
      ))
  ) {
    const audioTracks = await resolvePlaybackAudioTracks({
      upstreamUrl: session.upstreamRootUrl,
      group: session.group,
      title: session.title,
      existing: meta.audioTracks,
    });
    if (audioTracks && audioTracks.length > 1) {
      meta = { ...meta, audioTracks };
      metaDirty = true;
    }
  }

  if (metaDirty) {
    await persistSessionPlaybackMeta(id, meta).catch(() => undefined);
    session.meta = meta;
  }

  log.info("Session metadata served", {
    sessionId: id,
    upstreamHost: (() => {
      try {
        return new URL(session.upstreamRootUrl).host;
      } catch {
        return "(invalid-upstream-url)";
      }
    })(),
    aliasCount: session.urlAliases.size,
    cookieOrigins: Object.keys(session.cookieJar ?? {}).length,
    hasProxy: Boolean(session.proxyConfig),
    introSegments: meta.intro?.length ?? null,
    elapsedMs: Date.now() - started,
  });

  const mode = inferPlaybackModeFromUrl(session.upstreamRootUrl);
  let ext = "";
  if (mode === "progressive") ext = progressivePlaybackExtension(session.upstreamRootUrl);
  else if (mode === "hls") ext = ".m3u8";
  else if (mode === "mpegts") ext = ".ts";
  const selectedAudioIndex =
    meta.selectedAudioIndex != null && Number.isFinite(meta.selectedAudioIndex)
      ? Math.max(0, Math.floor(meta.selectedAudioIndex))
      : null;
  // When the user picks an alternate audio track that the browser cannot switch
  // live, remux through the compatibility transcoder with `-map 0:a:N`.
  // Samsung's web UI decodes MKV (incl. HEVC/HDR10) natively: direct play keeps HDR in the TV's
  // own pipeline and skips the slow CPU encode; the player falls back to the transcoder on error.
  const tizenDirectMkv =
    ext === ".mkv" &&
    selectedAudioIndex == null &&
    /Tizen/i.test(request.headers.get("user-agent") ?? "");
  // The native AVPlay app opts in explicitly: it switches audio/subtitle tracks itself, so a
  // server remux would only drop HDR and add a slow encode. Browsers keep the old behaviour.
  const clientTag = request.headers.get("x-zende-client");
  const nativeAvplay = clientTag === "avplay";
  // Tizen compatibility button: "avplay-remux" copies video, "avplay-compat" fully transcodes.
  const transcodeMode = clientTag === "avplay-remux" ? "copy" : clientTag === "avplay-compat" ? "full" : null;
  const needsBrowserTranscode =
    mode === "progressive" &&
    !nativeAvplay &&
    !tizenDirectMkv &&
    (ext === ".mkv" || selectedAudioIndex != null);
  const historyKey = await hashStreamUrl(session.upstreamRootUrl);
  const resumePositionSeconds =
    !session.accessGrantHash &&
    (meta.contentKind === "movie" || meta.contentKind === "episode")
      ? await findViewingPositionForUrl(
          session.ownerUserId ?? "__guest__",
          session.upstreamRootUrl,
        )
      : null;

  const safeMeta = clientSafePlaybackMeta(meta);
  const title =
    safeMeta.displayTitle?.trim() ||
    cleanMediaDisplayTitle(session.title) ||
    session.title;

  return NextResponse.json(
    {
      title,
      logo: session.logo ?? null,
      group: session.group ?? null,
      historyKey,
      resumePositionSeconds,
      playbackUrl: needsBrowserTranscode
        ? `/api/stream/transcode/${id}.m3u8${[
            selectedAudioIndex != null ? `a=${selectedAudioIndex}` : "",
            transcodeMode ? `v=${transcodeMode}` : "",
          ]
            .filter(Boolean)
            .map((q, i) => (i ? "&" : "?") + q)
            .join("")}`
        : `/api/stream/proxy/${id}${ext}`,
      playbackMode: needsBrowserTranscode ? "hls" : mode,
      transcoded: needsBrowserTranscode,
      playback: safeMeta,
    },
    { headers: { "Cache-Control": "private, no-store" } },
  );
}

/** Persist preferred audio track for server-side remux/transcode. */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
) {
  const { id } = await context.params;
  const session = await touchSession(id);
  if (!session) {
    return NextResponse.json({ error: "Unknown or expired session." }, { status: 404 });
  }
  const authorizationFailure = await authorizeStreamSession(request, session, id);
  if (authorizationFailure) return authorizationFailure;

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return NextResponse.json({ error: "Invalid JSON body." }, { status: 400 });
  }
  const rawIndex =
    body && typeof body === "object"
      ? (body as { selectedAudioIndex?: unknown }).selectedAudioIndex
      : undefined;
  const selectedAudioIndex =
    typeof rawIndex === "number" && Number.isFinite(rawIndex) && rawIndex >= 0
      ? Math.floor(rawIndex)
      : typeof rawIndex === "string" && /^\d+$/.test(rawIndex.trim())
        ? Number.parseInt(rawIndex.trim(), 10)
        : NaN;
  if (!Number.isFinite(selectedAudioIndex) || selectedAudioIndex < 0) {
    return NextResponse.json(
      { error: "selectedAudioIndex must be a non-negative integer." },
      { status: 400 },
    );
  }

  const prevIndex = session.meta.selectedAudioIndex ?? null;
  const meta = { ...session.meta, selectedAudioIndex };
  await persistSessionPlaybackMeta(id, meta);
  session.meta = meta;

  if (prevIndex !== selectedAudioIndex) {
    try {
      const { stopHlsTranscodeJobsForSession } = await import(
        "@/lib/stream/hls-transcode-manager"
      );
      stopHlsTranscodeJobsForSession(id);
    } catch {
      // Transcode manager unavailable in this runtime — safe to ignore.
    }
  }

  log.info("Session audio track preference updated", {
    sessionId: id,
    selectedAudioIndex,
    previous: prevIndex,
  });

  return NextResponse.json(
    { ok: true, selectedAudioIndex, playback: clientSafePlaybackMeta(meta) },
    { headers: { "Cache-Control": "private, no-store" } },
  );
}
