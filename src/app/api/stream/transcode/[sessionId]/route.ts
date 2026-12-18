import { createServerLogger } from "@/core/logging/server";
import { persistSessionPlaybackMeta } from "@/lib/playback/neighbor-watch-sessions";
import {
  ensureHlsTranscodeJob,
  readHlsPlaylist,
  readHlsSegment,
  sessionTranscodeBusy,
} from "@/lib/stream/hls-transcode-manager";
import { internalRelayFfmpegHeadersBlock } from "@/lib/stream/internal-relay-request";
import { isProgressiveMediaUrl } from "@/lib/stream/playback-url";
import {
  buildProgressiveVodPlaylist,
  TRANSCODE_HLS_SEGMENT_SECONDS,
} from "@/lib/stream/progressive-transcode";
import { kickSeekThumbs, readSeekThumb } from "@/lib/stream/seek-thumbs";
import { touchSession } from "@/lib/stream/stream-session-store";
import { authorizeStreamSession } from "@/lib/stream/stream-session-auth";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

const log = createServerLogger("api.stream.transcode");

function parseAsset(raw: string):
  | { kind: "playlist"; sessionId: string }
  | { kind: "segment"; sessionId: string; segmentNumber: string }
  | { kind: "thumb"; sessionId: string; index: number }
  | null {
  const playlist = /^([A-Za-z0-9_-]{8,128})\.m3u8$/.exec(raw);
  if (playlist) return { kind: "playlist", sessionId: playlist[1]! };
  const segment = /^([A-Za-z0-9_-]{8,128})-(\d{6})\.ts$/.exec(raw);
  if (segment) {
    return {
      kind: "segment",
      sessionId: segment[1]!,
      segmentNumber: segment[2]!,
    };
  }
  const thumb = /^([A-Za-z0-9_-]{8,128})-t(\d{5})\.jpg$/.exec(raw);
  if (thumb) {
    return { kind: "thumb", sessionId: thumb[1]!, index: Number(thumb[2]) };
  }
  return null;
}

export async function GET(
  request: Request,
  context: { params: Promise<{ sessionId: string }> },
) {
  const { sessionId: rawAsset } = await context.params;
  const asset = parseAsset(rawAsset);
  if (!asset) {
    return Response.json({ error: "Unknown compatibility asset." }, { status: 404 });
  }

  const session = await touchSession(asset.sessionId);
  if (!session) {
    return Response.json({ error: "Unknown or expired session." }, { status: 404 });
  }
  const authorizationFailure = await authorizeStreamSession(
    request,
    session,
    asset.sessionId,
  );
  if (authorizationFailure) return authorizationFailure;
  if (!isProgressiveMediaUrl(session.upstreamRootUrl)) {
    return Response.json({ error: "This stream is not progressive media." }, { status: 415 });
  }

  const port = Number.parseInt(process.env.PORT ?? "8077", 10) || 8077;
  const inputUrl =
    `http://127.0.0.1:${port}/api/stream/proxy/${encodeURIComponent(asset.sessionId)}.mkv`;
  const durationSeconds =
    session.meta.contentKind !== "live" &&
    session.meta.durationSeconds != null &&
    Number.isFinite(session.meta.durationSeconds) &&
    session.meta.durationSeconds > 0
      ? session.meta.durationSeconds
      : undefined;
  const audioTrackIndex = Math.max(
    0,
    Math.floor(session.meta.selectedAudioIndex ?? 0),
  );
  const requestUrl = new URL(request.url);
  const hdrQuery = requestUrl.searchParams.get("hdr");
  // Remux mode (`v=copy`): remember it on the session like hdr so relative segment URLs keep it.
  const vQuery = requestUrl.searchParams.get("v");
  const videoCopy = vQuery != null ? vQuery === "copy" : session.meta.videoCopy === true;
  if (vQuery != null && session.meta.videoCopy !== videoCopy) {
    session.meta = { ...session.meta, videoCopy };
    await persistSessionPlaybackMeta(asset.sessionId, session.meta).catch(() => undefined);
  }
  let enableHdrToneMap = session.meta.hdrToneMap === true;
  if (hdrQuery === "1" || hdrQuery === "true") enableHdrToneMap = true;
  else if (hdrQuery === "0" || hdrQuery === "false") enableHdrToneMap = false;

  // Remember the client preference on the session so relative segment URLs
  // (without ?hdr=) still use the same encode path for this watch.
  if (hdrQuery != null && session.meta.hdrToneMap !== enableHdrToneMap) {
    const meta = { ...session.meta, hdrToneMap: enableHdrToneMap };
    session.meta = meta;
    await persistSessionPlaybackMeta(asset.sessionId, meta).catch(() => undefined);
  }

  if (asset.kind === "thumb") {
    const jpg = await readSeekThumb(asset.sessionId, asset.index);
    if (!jpg) return new Response(null, { status: 404 });
    return new Response(new Uint8Array(jpg), {
      headers: { "Content-Type": "image/jpeg", "Cache-Control": "private, max-age=3600" },
    });
  }

  try {
    if (asset.kind === "playlist" && durationSeconds) {
      return new Response(
        buildProgressiveVodPlaylist(asset.sessionId, durationSeconds),
        {
          headers: {
            "Content-Type": "application/vnd.apple.mpegurl",
            "Cache-Control": "private, no-store",
            "X-Accel-Buffering": "no",
            "X-Zende-Transcoded": "hevc-mkv-to-h264-hls-vod",
            "X-Zende-Duration-Seconds": String(durationSeconds),
            "X-Zende-Audio-Track": String(audioTrackIndex),
            "X-Zende-Hdr-Tone-Map": enableHdrToneMap ? "1" : "0",
          },
        },
      );
    }

    const job = await ensureHlsTranscodeJob({
      sessionId: asset.sessionId,
      inputUrl,
      internalHeaders: internalRelayFfmpegHeadersBlock(),
      audioTrackIndex,
      enableHdrToneMap,
      videoCopy,
      ...(asset.kind === "segment" && durationSeconds
        ? {
            durationSeconds,
            targetSegment: Number(asset.segmentNumber),
          }
        : {}),
    });

    if (asset.kind === "segment") {
      if (durationSeconds) {
        kickSeekThumbs({
          sessionId: asset.sessionId,
          inputUrl,
          internalHeaders: internalRelayFfmpegHeadersBlock(),
          durationSeconds,
          focusSeconds: Number(asset.segmentNumber) * TRANSCODE_HLS_SEGMENT_SECONDS,
          isBusy: () => sessionTranscodeBusy(asset.sessionId),
        });
      }
      const body = await readHlsSegment(job, asset.segmentNumber);
      if (!body) return new Response(null, { status: 404 });
      if (Number(asset.segmentNumber) < 3 || Number(asset.segmentNumber) % 10 === 0) {
        log.info("compatibility segment served", {
          sessionId: asset.sessionId,
          segmentNumber: asset.segmentNumber,
          bytes: body.byteLength,
        });
      }
      const responseBody = Uint8Array.from(body).buffer;
      return new Response(responseBody, {
        headers: {
          "Content-Type": "video/mp2t",
          "Content-Length": String(body.byteLength),
          "Cache-Control": "private, no-store",
        },
      });
    }

    const playlist = (await readHlsPlaylist(job)).replace(
      /^segment-(\d{6})\.ts$/gm,
      `/api/stream/transcode/${asset.sessionId}-$1.ts`,
    );
    return new Response(playlist, {
      headers: {
        "Content-Type": "application/vnd.apple.mpegurl",
        "Cache-Control": "private, no-store",
        "X-Accel-Buffering": "no",
        "X-Zende-Transcoded": "hevc-mkv-to-h264-hls",
      },
    });
  } catch (error) {
    log.error("segmented compatibility stream unavailable", {
      sessionId: asset.sessionId,
      message: error instanceof Error ? error.message : String(error),
    });
    return Response.json(
      { error: "Compatibility stream could not start." },
      { status: 502 },
    );
  }
}
