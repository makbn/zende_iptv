import { NextResponse } from "next/server";
import { z } from "zod";

import { createServerLogger } from "@/core/logging/server";
import {
  gateApiRequest,
  getBearerToken,
  setStreamAccessCookie,
} from "@/lib/auth/gate-api";
import { PUBLIC_INTERNAL_ERROR } from "@/lib/http/public-error";
import { hashStreamUrl } from "@/lib/health/url-hash";
import { lookupEnabledProviderChannelsByUrls } from "@/lib/iptv/provider-store";
import { getProxyForChannel, ProxyNotReadyError } from "@/lib/proxies/proxy-store";
import { applyPublicCorsProxyUnwrap } from "@/lib/stream/public-cors-proxy-url";
import { normalizeXtreamLivePlaybackUrl } from "@/lib/stream/playback-url";
import { redactStreamUrlForLog } from "@/lib/stream/redact-stream-url";
import {
  attachIntroToPlaybackMeta,
  enrichPlaybackSearchMeta,
  inferContentKindFromUrl,
  resolvePlaybackDurationSeconds,
} from "@/lib/playback/resolve-duration";
import { resolvePlaybackAudioTracks } from "@/lib/playback/audio-tracks";
import {
  clientSafePlaybackMeta,
  materializeNeighborWatchIds,
} from "@/lib/playback/neighbor-watch-sessions";
import type { PlaybackSessionMeta } from "@/lib/playback/stream-session-meta";
import { cleanMediaDisplayTitle } from "@/lib/channel/channel-label";
import { createStreamSession } from "@/lib/stream/stream-session-store";
import { saveViewingHistoryEntry } from "@/lib/watch/viewing-history-store";
import {
  isChannelParentalBlocked,
  resolveParentalAccess,
} from "@/lib/parental/parental-control-store";

export const runtime = "nodejs";
const log = createServerLogger("api.stream.session");
const GUEST_USER_ID = "__guest__";

const neighborSchema = z.object({
  season: z.string().max(16),
  episodeNum: z.string().max(16),
  title: z.string().max(512),
  watchId: z.string().max(64).optional(),
  playUrl: z.string().min(4).max(8192).optional(),
  episodeIndex: z.number().int().min(0),
  durationSeconds: z.number().positive().optional(),
});

const bodySchema = z.object({
  url: z.string().min(4).max(8192),
  title: z.string().max(512).optional(),
  logo: z.string().max(8192).optional(),
  group: z.string().max(512).optional(),
  /**
   * When true (default), URLs shaped like `https://cors-proxy…/http://real-host/…` are
   * rewritten to `http://real-host/…` before the server fetches them (browser CORS bridges
   * are unnecessary for our proxy). Set false to keep the catalog URL exactly as given.
   */
  unwrapPublicCorsProxyUrls: z.boolean().optional(),
  /**
   * Seed cookie jar for the stream's origin — e.g. authenticated session
   * cookies extracted from a browser DevTools session. Name → value.
   */
  cookies: z.record(z.string(), z.string()).optional(),
  meta: z
    .object({
      contentKind: z.enum(["live", "movie", "episode"]).optional(),
      displayTitle: z.string().max(512).optional(),
      displaySubtitle: z.string().max(512).optional(),
      guideProviderId: z.string().max(128).optional(),
      guideTvgId: z.string().max(512).optional(),
      durationSeconds: z.number().positive().optional(),
      seriesId: z.string().max(64).optional(),
      seriesTitle: z.string().max(512).optional(),
      season: z.string().max(16).optional(),
      episodeNum: z.string().max(16).optional(),
      episodeTitle: z.string().max(512).optional(),
      episodeIndex: z.number().int().min(0).optional(),
      searchTitle: z.string().max(512).optional(),
      year: z.string().max(8).optional(),
      imdbId: z.string().max(32).optional(),
      tmdbId: z.string().max(32).optional(),
      hasPrevious: z.boolean().optional(),
      hasNext: z.boolean().optional(),
      previous: neighborSchema.optional(),
      next: neighborSchema.optional(),
      audioTracks: z
        .array(
          z.object({
            index: z.number().int().min(0),
            label: z.string().max(128),
            language: z.string().max(32).optional(),
          }),
        )
        .max(32)
        .optional(),
    })
    .optional(),
});

/**
 * Registers an upstream HLS / stream URL and returns an opaque id used by `/watch?id=…`
 * and `/api/stream/proxy/[id]`. Requires auth when enabled (same as other APIs).
 */
export async function POST(request: Request) {
  const gate = await gateApiRequest(request);
  if ("response" in gate) return gate.response;

  let json: unknown;
  try {
    json = await request.json();
  } catch {
    log.warn("Session create rejected: invalid JSON body");
    return NextResponse.json({ error: "Invalid JSON" }, { status: 400 });
  }

  const parsed = bodySchema.safeParse(json);
  if (!parsed.success) {
    log.warn("Session create rejected: schema validation failed", {
      issues: parsed.error.issues.length,
    });
    return NextResponse.json({ error: parsed.error.flatten() }, { status: 400 });
  }

  const parental = await resolveParentalAccess(request, gate);
  if (
    isChannelParentalBlocked(
      {
        name: parsed.data.title ?? "",
        groupTitle: parsed.data.group,
      },
      parental.blockedPatterns,
    )
  ) {
    return NextResponse.json(
      { error: "Channel is locked by parental controls." },
      { status: 403 },
    );
  }

  const rawUrl = parsed.data.url.trim();
  const unwrapPublicCorsProxyUrls =
    parsed.data.unwrapPublicCorsProxyUrls !== false;
  const resolvedUrl = applyPublicCorsProxyUnwrap(rawUrl, unwrapPublicCorsProxyUrls);
  const normalizedUrl = normalizeXtreamLivePlaybackUrl(resolvedUrl);
  const providerMatches = await lookupEnabledProviderChannelsByUrls([
    rawUrl,
    resolvedUrl,
    normalizedUrl,
  ]);
  const providerChannel =
    providerMatches.get(rawUrl) ??
    providerMatches.get(resolvedUrl) ??
    providerMatches.get(normalizedUrl);
  // Prefer the catalog's absolute play URL when the client sent a host-free
  // Xtream path (`/movie/…`) after the host-free storage migration.
  const catalogPlayUrl = providerChannel?.url?.trim() || "";
  const sessionUrl =
    catalogPlayUrl && /^https?:\/\//i.test(catalogPlayUrl)
      ? catalogPlayUrl
      : normalizedUrl;
  if (parental.blockedPatterns.length > 0) {
    if (
      providerChannel &&
      isChannelParentalBlocked(providerChannel, parental.blockedPatterns)
    ) {
      return NextResponse.json(
        { error: "Channel is locked by parental controls." },
        { status: 403 },
      );
    }
  }
  if (normalizedUrl !== resolvedUrl) {
    log.info("Rewrote live .ts URL to .m3u8 for browser playback", {
      from: redactStreamUrlForLog(resolvedUrl),
      to: redactStreamUrlForLog(normalizedUrl),
    });
  }

  let upstream: URL;
  try {
    upstream = new URL(sessionUrl);
  } catch {
    log.warn("Session create rejected: invalid stream URL", {
      rawUrlPreview: redactStreamUrlForLog(rawUrl),
      sessionUrlPreview: redactStreamUrlForLog(sessionUrl),
    });
    return NextResponse.json({ error: "Invalid stream URL." }, { status: 400 });
  }
  if (upstream.protocol !== "http:" && upstream.protocol !== "https:") {
    log.warn("Session create rejected: unsupported protocol", {
      protocol: upstream.protocol,
    });
    return NextResponse.json({ error: "Only http(s) streams are supported." }, { status: 400 });
  }

  // Channel / VPN routing uses the catalog URL hash (wrapped form if that is what is stored).
  const urlHash = await hashStreamUrl(rawUrl);
  let proxyConfig;
  try {
    proxyConfig = await getProxyForChannel(urlHash);
  } catch (err) {
    if (err instanceof ProxyNotReadyError) {
      log.warn("Session create blocked: proxy not ready", {
        urlHash,
        reason: err.message,
      });
      return NextResponse.json({ error: err.message }, { status: 409 });
    }
    log.error("Session create failed while resolving proxy", {
      urlHash,
      message: err instanceof Error ? err.message : String(err),
    });
    return NextResponse.json({ error: PUBLIC_INTERNAL_ERROR }, { status: 500 });
  }

  try {
    const started = Date.now();
    let meta: PlaybackSessionMeta = parsed.data.meta ?? {};
    if (providerChannel?.providerId?.trim() && providerChannel.tvgId?.trim()) {
      meta = {
        ...meta,
        guideProviderId: meta.guideProviderId?.trim() || providerChannel.providerId.trim(),
        guideTvgId: meta.guideTvgId?.trim() || providerChannel.tvgId.trim(),
      };
    }
    const inferred = inferContentKindFromUrl(upstream.href);
    if (inferred) {
      if (!meta.contentKind || (meta.contentKind === "live" && inferred !== "live")) {
        meta = { ...meta, contentKind: inferred };
      }
    }
    // Independent upstream lookups run concurrently: they used to be awaited one by one,
    // which put several seconds of dead air before the first byte on cold titles.
    const stepMs: Record<string, number> = {};
    const timed = async <T,>(name: string, work: Promise<T>): Promise<T> => {
      const t0 = Date.now();
      try {
        return await work;
      } finally {
        stepMs[name] = Date.now() - t0;
      }
    };
    const title = (parsed.data.title ?? "").trim() || "Live";
    const [resolvedDuration, enriched] = await Promise.all([
      timed("duration", resolvePlaybackDurationSeconds(upstream.href, meta)),
      timed("enrich", enrichPlaybackSearchMeta(upstream.href, meta, title)),
    ]);
    meta = enriched;
    if (resolvedDuration && !meta.durationSeconds) {
      meta = { ...meta, durationSeconds: resolvedDuration };
    }
    const displayTitle =
      meta.displayTitle?.trim() ||
      cleanMediaDisplayTitle(parsed.data.title) ||
      (parsed.data.title ?? "").trim() ||
      "Live";
    const wantsAudioTracks =
      meta.contentKind === "movie" || meta.contentKind === "episode" || !meta.contentKind;
    const [withIntro, audioTracks] = await Promise.all([
      timed("intro", attachIntroToPlaybackMeta(meta)),
      wantsAudioTracks
        ? timed(
            "audio",
            resolvePlaybackAudioTracks({
              upstreamUrl: upstream.href,
              group: parsed.data.group,
              title: displayTitle,
              existing: meta.audioTracks,
            }),
          )
        : Promise.resolve(undefined),
    ]);
    meta = { ...withIntro, displayTitle };
    if (audioTracks && audioTracks.length > 1) {
      meta = { ...meta, audioTracks };
    }
    meta = await materializeNeighborWatchIds(meta, {
      ownerUserId: gate.authEnabled ? gate.user.id : undefined,
      proxyConfig: proxyConfig ?? undefined,
      logo: parsed.data.logo?.trim() || undefined,
      group: parsed.data.group?.trim() || undefined,
    });

    const id = await createStreamSession({
      ownerUserId: gate.authEnabled ? gate.user.id : undefined,
      upstreamRootUrl: upstream.href,
      title: displayTitle,
      logo: parsed.data.logo?.trim() || undefined,
      group: parsed.data.group?.trim() || undefined,
      cookies: parsed.data.cookies,
      proxyConfig: proxyConfig ?? undefined,
      meta,
    });
    if (meta.contentKind === "live") {
      await saveViewingHistoryEntry(
        gate.authEnabled ? gate.user.id : GUEST_USER_ID,
        {
          url: upstream.href,
          name: displayTitle,
          tvgLogo: parsed.data.logo,
          groupTitle: parsed.data.group,
          playback: clientSafePlaybackMeta(meta),
        },
        { incrementOpenCount: true },
      );
    }
    log.info("Stream session created", {
      sessionId: id,
      upstreamHost: upstream.host,
      hasProxy: Boolean(proxyConfig),
      hasSeedCookies: Boolean(parsed.data.cookies && Object.keys(parsed.data.cookies).length > 0),
      unwrappedCorsProxyUrl: rawUrl !== resolvedUrl,
      stepMs,
      elapsedMs: Date.now() - started,
    });
    const response = NextResponse.json({ id });
    if (gate.authEnabled) {
      const token = getBearerToken(request);
      if (token) setStreamAccessCookie(response, request, token);
    }
    return response;
  } catch (err) {
    log.error("Session create failed", {
      upstreamHost: upstream.host,
      message: err instanceof Error ? err.message : String(err),
    });
    return NextResponse.json({ error: PUBLIC_INTERNAL_ERROR }, { status: 500 });
  }
}
