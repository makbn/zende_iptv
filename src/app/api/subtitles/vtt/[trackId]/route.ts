import { NextResponse } from "next/server";

import { vttToSrt } from "@/lib/subtitles/vtt-to-srt";
import {
  readSubtitleVtt,
  SUBTITLE_CACHE_MAX_AGE_SEC,
} from "@/lib/subtitles/subtitle-cache";

export const runtime = "nodejs";

type RouteContext = { params: Promise<{ trackId: string }> };

export async function GET(request: Request, context: RouteContext) {
  const { trackId } = await context.params;
  const cached = readSubtitleVtt(trackId);
  if (!cached) {
    return NextResponse.json({ error: "Subtitle expired or not found." }, { status: 404 });
  }

  if (new URL(request.url).searchParams.get("format") === "srt") {
    return new NextResponse(vttToSrt(cached.vtt), {
      status: 200,
      headers: {
        "Content-Type": "application/x-subrip; charset=utf-8",
        "Cache-Control": `private, max-age=${SUBTITLE_CACHE_MAX_AGE_SEC}`,
      },
    });
  }

  return new NextResponse(cached.vtt, {
    status: 200,
    headers: {
      "Content-Type": "text/vtt; charset=utf-8",
      "Cache-Control": `private, max-age=${SUBTITLE_CACHE_MAX_AGE_SEC}`,
    },
  });
}
