export interface Word {
  at: number;
  text: string;
  /** Explicit end time when closed by an empty or whitespace pause `<mm:ss.xxx>` marker. */
  end?: number;
  /** Normalized cumulative display width before/after this word (0..1), precomputed at parse time. */
  from: number;
  to: number;
}

export interface Line {
  at: number;
  text: string;
  /** When the line is over, if the LRC says so with an empty timed line. */
  end?: number;
  /** Word timings of the primary line, when present. */
  words?: Word[];
}

function charWidth(cp: number): number {
  if (cp === 0x20 || cp === 0x09 || cp === 0xA0) return 0.3;
  if (
    (cp >= 0x1100 && cp <= 0x115F) ||
    (cp >= 0x2E80 && cp <= 0xA4CF) ||
    (cp >= 0xAC00 && cp <= 0xD7A3) ||
    (cp >= 0xF900 && cp <= 0xFAFF) ||
    (cp >= 0xFE10 && cp <= 0xFE6F) ||
    (cp >= 0xFF01 && cp <= 0xFF60) ||
    (cp >= 0xFFE0 && cp <= 0xFFE6) ||
    (cp >= 0x1F000 && cp <= 0x3FFFF)
  ) return 1;
  return 0.55;
}

function textWidth(s: string): number {
  let w = 0;
  for (const ch of s) w += charWidth(ch.codePointAt(0)!);
  return w;
}

function parseWords(body: string, lineAt: number, shift: number): Word[] | undefined {
  const matches = [...body.matchAll(/<(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?>/g)];
  if (!matches.length) return undefined;
  const clean = (s: string) => s.replace(/<\d+:[\d.:]+>/g, '');
  const pieces: { at: number; text: string }[] = [];
  const prefix = clean(body.slice(0, matches[0].index!)).trimStart();
  if (prefix) pieces.push({ at: lineAt, text: prefix });
  for (let i = 0; i < matches.length; i++) {
    const m = matches[i];
    const at = Number(m[1]) * 60000 + Number(m[2]) * 1000 + Number((m[3] ?? '').padEnd(3, '0')) - shift;
    const start = m.index! + m[0].length;
    const end = i + 1 < matches.length ? matches[i + 1].index! : body.length;
    pieces.push({ at, text: clean(body.slice(start, end)) });
  }
  for (let i = 0; i < pieces.length; i++) {
    pieces[i].text = pieces[i].text.trimStart();
    if (pieces[i].text.length > 0) break;
  }
  for (let i = pieces.length - 1; i >= 0; i--) {
    pieces[i].text = pieces[i].text.trimEnd();
    if (pieces[i].text.length > 0) break;
  }
  let prev = lineAt, cursor = 0;
  const words: Word[] = [];
  for (const p of pieces) {
    if (!p.text.trim()) {
      if (words.length > 0) {
        const at = Math.max(prev, p.at);
        prev = at;
        const last = words[words.length - 1];
        if (last.end === undefined) last.end = at;
        if (p.text.length > 0) cursor += textWidth(p.text);
      }
      continue;
    }
    const at = Math.max(prev, p.at);
    prev = at;
    const from = cursor;
    cursor += textWidth(p.text);
    words.push({ at, text: p.text, from, to: cursor });
  }
  if (!words.length || cursor <= 0) return undefined;
  for (const w of words) {
    w.from /= cursor;
    w.to /= cursor;
  }
  return words;
}

/** Reads LRC; lines without a time are dropped. */
export function parseLRC(s: string): Line[] {
  const out: Line[] = [];
  const rows = s.replace(/^\uFEFF/, '').split(/\r\n?|\n/);
  const offset = rows.map((row) => /^\s*\[offset:\s*([+-]?\d{1,7})\s*\]/i.exec(row)).filter((match) => match !== null).at(-1);
  const shift = Math.max(-60000, Math.min(60000, Number(offset?.[1] ?? 0) || 0));
  const ends: number[] = [];
  for (const raw of rows) {
    const times = [...raw.matchAll(/\[(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?\]/g)];
    const body = raw.replace(/\[(?:\d+:[\d.:]+|[a-z]+:[^\]]*)\]/gi, '');
    const text = body.replace(/<\d+:[\d.:]+>/g, '').trim();
    for (const t of times) {
      const minute = Number(t[1]);
      if (minute > 2147483647) continue;
      const at = minute * 60000 + Number(t[2]) * 1000 + Number((t[3] ?? '').padEnd(3, '0')) - shift;
      // An empty timed line marks where the singing stops, so an interlude is known, not guessed.
      if (!text) ends.push(at);
      else {
        const words = times.length === 1 ? parseWords(body, at, shift) : undefined;
        out.push(words ? { at, text, words } : { at, text });
      }
    }
  }
  const lines = out.sort((a, b) => a.at - b.at).reduce<Line[]>((lines, line) => {
    const previous = lines.at(-1);
    if (previous?.at !== line.at) lines.push(line);
    else if (!previous.text.split('\n').includes(line.text)) previous.text += `\n${line.text}`;
    return lines;
  }, []);
  ends.sort((a, b) => a - b);
  lines.forEach((l, k) => {
    const next = lines[k + 1]?.at ?? Infinity, end = ends.find((e) => e > l.at && e <= next);
    if (end !== undefined && end < next) l.end = end;
  });
  return lines;
}

/** How long line k is sung: to its marked end, else to the next line, never through a long interlude. */
export function spanOf(lines: Line[], k: number) {
  const l = lines[k];
  if (l.end !== undefined) return Math.max(400, l.end - l.at);
  const next = lines[k + 1]?.at ?? l.at + 4000;
  return Math.min(Math.max(400, next - l.at), 600 + l.text.length * 420);
}

/** How far line k has been sung (0..1): follows real word timings when present, else matches spanOf linearly. */
export function progressOf(lines: Line[], k: number, at: number): number {
  if (k < 0 || k >= lines.length || !Number.isFinite(at)) return 0;
  const l = lines[k];
  const words = l.words;
  if (!words?.length) return Math.min(1, Math.max(0, (at - l.at) / spanOf(lines, k)));
  if (at < words[0].at) return 0;
  let left = 0, right = words.length;
  while (left < right) {
    const mid = (left + right) >>> 1;
    if (words[mid].at <= at) left = mid + 1;
    else right = mid;
  }
  const j = left - 1;
  const w = words[j];
  const end = w.end ?? (j + 1 < words.length ? words[j + 1].at : l.at + spanOf(lines, k));
  if (at >= end || end <= w.at) return Math.min(1, Math.max(0, w.to));
  return Math.min(1, Math.max(0, w.from + (w.to - w.from) * ((at - w.at) / (end - w.at))));
}

/** The interlude at time `at`, if the song is in one: before the first line, or after a line marked as over. */
export function restAt(lines: Line[], k: number, at: number): { next: number; from: number; to: number } | null {
  const REST = 4000;
  if (k < 0) return lines[0] && lines[0].at >= REST ? { next: 0, from: 0, to: lines[0].at } : null;
  const l = lines[k], n = lines[k + 1];
  if (!n || l.end === undefined || at < l.end || n.at - l.end < REST) return null;
  return { next: k + 1, from: l.end, to: n.at };
}

export function lineAt(lines: Line[], at: number) {
  let left = 0, right = lines.length;
  while (left < right) {
    const middle = (left + right) >>> 1;
    if (lines[middle].at <= at) left = middle + 1;
    else right = middle;
  }
  return left - 1;
}

/** Words without times, as written. */
export function plainLyrics(s: string): Line[] {
  return s.split(/\r?\n/).map((l) => l.replace(/\[[^\]]*\]/g, '').trim()).filter(Boolean).map((text) => ({ at: 0, text }));
}
