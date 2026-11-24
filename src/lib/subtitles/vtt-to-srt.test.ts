import { describe, expect, it } from "vitest";

import { vttToSrt } from "./vtt-to-srt";

describe("vttToSrt", () => {
  it("converts timing, drops header/notes/tags and numbers cues", () => {
    const vtt = "WEBVTT\n\nNOTE hi\n\n00:00:01.500 --> 00:00:03.000 align:start\n<i>Hello</i>\n\n01:02.000 --> 01:04.250\nWorld\nline 2\n";
    expect(vttToSrt(vtt)).toBe(
      "1\n00:00:01,500 --> 00:00:03,000\nHello\n\n2\n00:01:02,000 --> 00:01:04,250\nWorld\nline 2\n",
    );
  });
});
