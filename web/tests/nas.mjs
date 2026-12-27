// 一台只在内存里的假服务端，做法照 docs/api.md「播放会话」。真的规则由 Go 那边测。
export class NAS {
  all = new Map();
  keys = new Set();
  library = 10;
  boot = 1;
  offline = false;
  dead = new Set();
  /** 答复之前卡住，或者做了却没送到 */
  hold;
  loseReply = false;
  sent = [];
  /** 歌的资料，没写的随便起一个 */
  names = {};
  n = 0;

  ask = async (method, path, body) => {
    this.sent.push({ method, path, body });
    if (this.hold) await this.hold;
    await Promise.resolve();
    if (this.offline) throw Object.assign(new Error('连不上'), { status: 0, code: 'offline' });
    const out = this.answer(method, path, body);
    if (this.loseReply) { this.loseReply = false; throw Object.assign(new Error('连不上'), { status: 0, code: 'offline' }); }
    return out === undefined ? undefined : JSON.parse(JSON.stringify(out));
  };
  fail(status, code) { throw Object.assign(new Error(code), { status, code }); }
  expand(source) {
    if (source.type === 'songs') return source.songs.map((x) => x.id ?? x.online);
    if (source.type === 'empty') return this.fail(404, 'empty');
    return Array.from({ length: this.library }, (_, i) => i + 1);
  }
  answer(method, path, body) {
    const [, id, what] = path.replace('/api/client/v1/play-sessions', '').split(/[/?]/);
    if (method === 'GET' && !id) return { sessions: [...this.all.values()].reverse().map((s) => ({ ...this.view(s), current: s.at >= 0 ? this.entry(s, s.at, s.order.indexOf(s.at), s.round) : undefined })) };
    if (method === 'POST' && !id) {
      const old = [...this.all.values()].find((s) => s.key === body.key);
      if (old) return this.view(old, true);
      if (this.keys.has(body.key)) this.fail(410, 'stale_create');
      const ids = this.expand(body.source), start = body.start ?? (body.track_id ? ids.indexOf(body.track_id) : 0);
      if (start < 0) this.fail(409, 'track_moved');
      this.keys.add(body.key);
      const s = { id: `s${++this.n}`, key: body.key, rows: ids.map((x, slot) => ({ slot, id: x, kind: 'listed' })), order: ids.map((_, slot) => slot), at: start, round: 0, mode: body.mode, rev: 1, seq: 0, position: body.position_ms ?? 0, done: new Map(), list: body.list ?? '列表', slots: ids.length,
        source: body.source, follow: body.follow,
        playlist: body.source.type === 'playlist' ? body.source.id : undefined };
      if (body.mode === 'shuffle' && !body.source.dealt) this.mix(s);
      if (body.follow) for (let x = 1; x <= this.library; x++) if (!ids.includes(x)) { s.rows.push({ slot: s.slots, id: x, kind: 'auto' }); s.order.push(s.slots++); }
      this.all.set(s.id, s);
      while (this.all.size > 3) this.all.delete(this.all.keys().next().value);
      return this.view(s, true);
    }
    if (method === 'DELETE') { if (id) this.all.delete(id); else this.all.clear(); return undefined; }
    const s = this.all.get(id);
    if (!s) this.fail(404, 'no_session');
    if (what === 'restore') return { ...this.view(s, true), ...this.origin(s) };
    if (what === 'window') {
      const q = new URL(path, 'http://nas').searchParams;
      if (q.has('from')) return { ...this.view(s), check: this.check(), window: this.page(s, Number(q.get('from')), Number(q.get('limit'))) };
      const slot = q.has('around') ? Number(q.get('around')) : s.at, there = s.order.includes(slot);
      return { ...this.view(s, true, there ? slot : s.at, Number(q.get('before')), Number(q.get('after'))), gone: there ? undefined : [slot] };
    }
    return this.ops(s, body);
  }
  /** 手选的和改过的，按现在的顺序给出全部歌 */
  origin(s) {
    if (s.source && s.source.type !== 'songs') return { source: s.source, follow: s.follow };
    const rows = s.order.map((x) => s.rows[x]).filter((x) => !s.follow || x.kind !== 'auto');
    return { source: { type: 'songs', songs: rows.map((x) => (typeof x.id === 'number' ? { id: x.id } : { online: x.id })), dealt: s.mode === 'shuffle' }, follow: s.follow };
  }
  /** 没给条目号时按歌找，找不到是 -2 */
  slot(s, slot, entry) { return entry ? s.rows.find((x) => x.id === (entry.id ?? entry.online) && s.order.includes(x.slot))?.slot ?? -2 : slot; }
  check() { return `${this.boot}.${[...this.dead].join()}`; }
  mix(s) { const rest = s.order.filter((x) => x !== s.at).reverse(); s.order = s.at >= 0 ? [s.at, ...rest] : rest; }
  entry(s, slot, index, round) {
    const x = s.rows[slot];
    return { slot, index, round, kind: x.kind, ...(typeof x.id === 'number' ? { id: x.id } : { online: x.id }), title: `歌${x.id}`, artist: '虚拟歌手', duration_ms: 1000, ...this.names[x.id], playable: !this.dead.has(x.id), why: this.dead.has(x.id) ? '没有了' : undefined };
  }
  page(s, from, limit) {
    const n = s.order.length, end = Math.min(from + limit, s.mode !== 'order' && n > 1 ? 2 * n : n), out = [];
    for (let k = from; k < end; k++) {
      const i = k % n, next = k >= n;
      out.push(this.entry(s, next && s.mode === 'shuffle' ? s.order[n - 1 - i] : s.order[i], i, s.round + (next ? 1 : 0)));
    }
    return out;
  }
  view(s, window = false, at = s.at, before = 50, after = 200) {
    const i = Math.max(0, s.order.indexOf(at)), from = Math.max(0, i - before);
    return { id: s.id, rev: s.rev, total: s.order.length, mode: s.mode, at: s.at, index: s.order.indexOf(s.at), round: s.round, position_ms: s.position, seq: s.seq, list: s.list, playlist_id: s.playlist, ...(window ? { check: this.check(), window: this.page(s, from, i - from + 1 + after) } : {}) };
  }
  ops(s, body) {
    for (const op of body.ops) if (op.op === 'insert') this.expand(op.source); // 有一个不对，一个都不做
    const was = { rev: s.rev, round: s.round }, gone = [];
    let step = 'keep';
    for (const raw of body.ops) {
      const op = { ...raw, slot: this.slot(s, raw.slot, raw.entry), after: this.slot(s, raw.after, raw.after_entry) };
      if (op.op === 'at') {
        if (op.seq <= s.seq) continue;
        s.seq = op.seq;
        const ahead = op.round - s.round;
        if (!s.order.includes(op.slot) || ahead < 0 || ahead > 1) { gone.push(op.slot); continue; }
        if (ahead) { s.round++; if (s.mode === 'shuffle') s.order.reverse(); }
        [s.at, s.position, step] = [op.slot, op.position_ms, 'keep'];
        continue;
      }
      if (s.done.has(op.key)) { if (s.done.get(op.key) !== 'keep') step = s.done.get(op.key); continue; }
      let mine = 'keep';
      if (['remove', 'move', 'swap'].includes(op.op) && !s.order.includes(op.slot)) gone.push(op.slot);
      else if (op.op === 'remove') {
        const i = s.order.indexOf(op.slot);
        if (s.at === op.slot) {
          const to = s.order[i + 1] ?? (s.mode === 'order' ? undefined : s.order[0]);
          mine = to === undefined || to === op.slot ? 'stop' : 'play';
          s.at = mine === 'play' ? to : s.order[i - 1] ?? -1;
          s.position = 0;
        }
        s.order.splice(i, 1);
        s.rev++;
      } else if (op.op === 'insert') {
        for (const x of this.expand(op.source)) {
          let row = s.rows.find((r) => r.id === x && s.order.includes(r.slot));
          if (row?.slot === s.at) continue;
          if (row) s.order.splice(s.order.indexOf(row.slot), 1); else s.rows.push(row = { slot: s.slots++, id: x, kind: 'queued' });
          row.kind = 'queued';
          const auto = s.order.findIndex((y, i) => i > s.order.indexOf(s.at) && s.rows[y].kind === 'auto');
          s.order.splice(op.where === 'next' ? s.order.indexOf(s.at) + 1 : auto < 0 ? s.order.length : auto, 0, row.slot);
          if (s.at < 0) s.at = row.slot;
        }
        s.rev++;
      } else if (op.op === 'move') {
        s.order.splice(s.order.indexOf(op.slot), 1);
        s.order.splice(s.order.indexOf(op.after) + 1, 0, op.slot);
        s.rev++;
      } else if (op.op === 'mode') {
        if (op.mode === 'shuffle') this.mix(s); else if (op.mode !== 'one') s.order.sort((a, b) => a - b);
        s.mode = op.mode;
        s.rev++;
      } else if (op.op === 'swap') { s.rows[op.slot].id = op.song.id ?? op.song.online; s.rev++; } else { s.order = [s.at]; s.rev++; }
      if (op.op !== 'mode') s.source = s.follow = undefined;
      s.done.set(op.key, mine);
      if (mine !== 'keep') step = mine;
    }
    const changed = body.rev !== s.rev || was.rev !== s.rev || gone.length || body.check && body.check !== this.check();
    return { ...this.view(s, !!changed), step, gone: gone.length ? gone : undefined };
  }
  get now() { return [...this.all.values()].pop(); }
  ids(s = this.now) { return s.order.map((x) => s.rows[x].id); }
  playing(s = this.now) { return s.rows[s.at]?.id; }
  /** 当成 HTTP 接口用：{ status, json } */
  http(method, path, body) {
    this.sent.push({ method, path, body });
    try { return { status: 200, json: this.answer(method, path, body) ?? {} }; } catch (e) { return { status: e.status ?? 500, json: { error: e.code, message: e.message } }; }
  }
}

// 构造合法 CBR MP3（MPEG1 Layer 3, 128kbps, 44100Hz, stereo, 每帧 417 字节）
export function makeMp3(seconds = 30) {
  const frameSize = 417;
  const frames = Math.ceil((seconds * 44100) / 1152);
  const buf = Buffer.alloc(frames * frameSize);
  for (let i = 0; i < frames; i++) {
    const off = i * frameSize;
    buf[off] = 0xff;
    buf[off + 1] = 0xfb;
    buf[off + 2] = 0x90;
    buf[off + 3] = 0x04;
  }
  return buf;
}
