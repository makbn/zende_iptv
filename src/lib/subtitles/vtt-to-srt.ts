/** Samsung AVPlay renders SRT/SMI external subtitles but not WebVTT, so the TV app asks for SRT. */
export function vttToSrt(vtt: string): string {
  const cues: string[] = [];
  let n = 0;
  for (const block of vtt.replace(/\r\n?/g, "\n").split(/\n{2,}/)) {
    const lines = block.split("\n").filter((l) => l.trim() !== "");
    const at = lines.findIndex((l) => l.includes("-->"));
    if (at < 0) continue; // WEBVTT header, NOTE and STYLE blocks have no timing line
    const timing = lines[at]
      .replace(/\s+(?:align|position|line|size|vertical):\S+/g, "")
      .replace(/(\d{2}:\d{2}:\d{2})\.(\d{3})/g, "$1,$2")
      .replace(/(^|\s)(\d{2}:\d{2})\.(\d{3})/g, "$100:$2,$3"); // cue times may omit the hour
    const text = lines.slice(at + 1).join("\n").replace(/<\/?[^>]+>/g, "");
    if (text.trim()) cues.push(`${++n}\n${timing}\n${text}`);
  }
  return cues.join("\n\n") + "\n";
}
