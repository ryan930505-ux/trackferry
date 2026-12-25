import { useMemo, useRef, useState, type ChangeEvent, type DragEvent } from 'react';
import {
  api,
  ApiError,
  type ImportCommitItem,
  type ImportCommitResult,
  type ImportPreviewItem,
  type ImportPreviewResult,
} from '../api';
import { listsChanged } from './Heart';
import { Sheet } from './Sheet';

const FORMAT_LABELS: Record<string, string> = {
  json: 'TrackFerry JSON',
  m3u8: 'M3U8 歌单',
  csv: 'CSV 表格',
  text: '文本清单',
};

const LEVEL_LABELS: Record<string, string> = {
  L1: '精确',
  L2: '路径',
  L3: '元数据',
  L4: '在线兜底',
};

/** 单个歌单（或收藏）的脱敏导出按钮与弹窗。 */
export function PlaylistExportButton({ id, name }: { id: string; name: string }) {
  const [open, setOpen] = useState(false);
  const base = `/api/lists/${encodeURIComponent(id)}/export`;
  return (
    <>
      <button type="button" className="btn btn-quiet btn-small" aria-haspopup="dialog" onClick={() => setOpen(true)}>
        导出
      </button>
      {open && (
        <Sheet title={`导出「${name}」`} onClose={() => setOpen(false)}>
          <div className="pt-export">
            <ul className="pt-export-list">
              <li>
                <a className="pt-export-row" href={`${base}?format=m3u8`} download onClick={() => setOpen(false)}>
                  <span className="pt-export-ic" aria-hidden="true">
                    <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round">
                      <path d="M5 7h10M5 12h8M5 17h6" />
                      <path d="M18 11v7a2 2 0 1 1-1.5-1.94" />
                    </svg>
                  </span>
                  <span className="pt-export-body">
                    <b>M3U8 通用歌单</b>
                    <small>标准 #EXTINF 歌手与歌名 + 相对路径，通用兼容 Navidrome、Emby、Jellyfin、foobar2000</small>
                  </span>
                  <svg className="pt-export-dl" viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M10 3.5v9M6.5 9.5L10 13l3.5-3.5M4 15.5h12" />
                  </svg>
                </a>
              </li>
              <li>
                <a className="pt-export-row" href={`${base}?format=json`} download onClick={() => setOpen(false)}>
                  <span className="pt-export-ic" aria-hidden="true">
                    <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round">
                      <path d="M8 5c-1.5 0-2 .8-2 2v3c0 1-.8 2-2 2 1.2 0 2 1 2 2v3c0 1.2.5 2 2 2" />
                      <path d="M16 5c1.5 0 2 .8 2 2v3c0 1 .8 2 2 2-1.2 0-2 1-2 2v3c0 1.2-.5 2-2 2" />
                    </svg>
                  </span>
                  <span className="pt-export-body">
                    <b>TrackFerry 无损备份</b>
                    <small>含完整曲单元数据与公开在线标识，适合跨机迁库、版本管理与无损恢复</small>
                  </span>
                  <svg className="pt-export-dl" viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M10 3.5v9M6.5 9.5L10 13l3.5-3.5M4 15.5h12" />
                  </svg>
                </a>
              </li>
            </ul>
            <p className="pt-privacy">
              <svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <path d="M8 1.8l5 2v4.1c0 3.1-2.1 5.2-5 6.3-2.9-1.1-5-3.2-5-6.3V3.8l5-2z" />
              </svg>
              <span>严格脱敏：不包含服务器内网地址、登录凭据或网盘签名直链</span>
            </p>
          </div>
        </Sheet>
      )}
    </>
  );
}

/** 通用歌单导入按钮：支持上传 M3U8/JSON/CSV/TXT 文件或粘贴纯文本，两阶段预检后确认落库。 */
export function PlaylistImportButton({ onImported, compact = false }: { onImported?: (firstID?: string) => void; compact?: boolean }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" className="btn btn-small btn-quiet" aria-haspopup="dialog" onClick={() => setOpen(true)}>
        {compact ? '导入' : '导入歌单'}
      </button>
      {open && (
        <PlaylistImportSheet
          onClose={() => setOpen(false)}
          onImported={(id) => {
            setOpen(false);
            onImported?.(id);
          }}
        />
      )}
    </>
  );
}

interface ItemDraft {
  skip: boolean;
  trackID?: number;
}

export function PlaylistImportSheet({ onClose, onImported }: { onClose: () => void; onImported: (firstID?: string) => void }) {
  const [tab, setTab] = useState<'file' | 'paste'>('file');
  const [filename, setFilename] = useState('');
  const [fileSize, setFileSize] = useState(0);
  const [content, setContent] = useState('');
  const [playlistName, setPlaylistName] = useState('');
  const [dragging, setDragging] = useState(false);
  const [busy, setBusy] = useState<'preview' | 'commit' | ''>('');
  const [error, setError] = useState('');
  const [preview, setPreview] = useState<ImportPreviewResult | null>(null);
  const [activeIdx, setActiveIdx] = useState(0);
  const [itemFilter, setItemFilter] = useState<'all' | 'library' | 'fallback' | 'unmatched'>('all');
  const [names, setNames] = useState<Record<number, string>>({});
  const [drafts, setDrafts] = useState<Record<string, ItemDraft>>({});
  const [conflict, setConflict] = useState<'merge' | 'copy' | 'replace'>('merge');
  const [includeFallback, setIncludeFallback] = useState(true);
  const [visibleLimit, setVisibleLimit] = useState(200);
  const [readingFile, setReadingFile] = useState(false);
  const [result, setResult] = useState<ImportCommitResult | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const readSeqRef = useRef(0);

  const readFile = (file: File) => {
    const seq = ++readSeqRef.current;
    if (file.size > 10 * 1024 * 1024) {
      setFilename('');
      setFileSize(0);
      setContent('');
      setReadingFile(false);
      setError('文件超过 10 MB，请拆分后再导入');
      return;
    }
    setError('');
    setReadingFile(true);
    setFilename(file.name);
    setFileSize(file.size);
    setContent('');
    const reader = new FileReader();
    reader.onload = () => {
      if (seq !== readSeqRef.current) return;
      const text = typeof reader.result === 'string' ? reader.result : '';
      setContent(text);
      setReadingFile(false);
    };
    reader.onerror = () => {
      if (seq !== readSeqRef.current) return;
      setFilename('');
      setFileSize(0);
      setContent('');
      setReadingFile(false);
      setError('读取文件失败，请重新选择');
    };
    reader.readAsText(file, 'utf-8');
  };

  const onFileChange = (e: ChangeEvent<HTMLInputElement>) => {
    const f = e.target.files?.[0];
    if (f) readFile(f);
  };

  const onDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    const f = e.dataTransfer.files?.[0];
    if (f) readFile(f);
  };

  const runPreview = async () => {
    if (readingFile) {
      setError('文件正在读取中，请稍候');
      return;
    }
    if (!content.trim()) {
      setError(tab === 'file' ? '请先选择一个歌单文件' : '请先粘贴歌单内容');
      return;
    }
    setBusy('preview');
    setError('');
    try {
      const res = await api.previewPlaylistImport({
        filename: tab === 'file' ? filename : undefined,
        content,
        playlist_name: playlistName.trim() || undefined,
      });
      setPreview(res);
      setActiveIdx(0);
      setItemFilter('all');
      setVisibleLimit(200);
      setConflict('merge');
      const initNames: Record<number, string> = {};
      res.playlists.forEach((p, idx) => { initNames[idx] = p.name; });
      setNames(initNames);
      setDrafts({});
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '解析失败');
    } finally {
      setBusy('');
    }
  };

  const hasConflict = useMemo(
    () => (preview?.playlists ?? []).some((p, idx) => {
      if (p.is_favorites || !p.existing_id) return false;
      const curName = ((names[idx] ?? p.name).trim() || p.name).toLowerCase();
      return curName === p.name.trim().toLowerCase();
    }),
    [preview, names],
  );

  const keyOf = (plIdx: number, itemIdx: number) => `${plIdx}:${itemIdx}`;

  const draftOf = (plIdx: number, it: ImportPreviewItem): ItemDraft =>
    drafts[keyOf(plIdx, it.index)] ?? { skip: it.status === 'unmatched', trackID: it.track_id };

  const effectiveWriteCount = (plIdx: number, pl: ImportPreviewResult['playlists'][number]) => {
    let n = 0;
    for (const it of pl.items) {
      const d = draftOf(plIdx, it);
      if (d.skip) continue;
      if (!d.trackID && !it.online_key && !includeFallback) continue;
      if (it.status === 'fallback' && !d.trackID && !includeFallback) continue;
      if (it.status === 'unmatched') continue;
      n++;
    }
    return n;
  };

  const totalEffectiveCount = useMemo(
    () => (preview?.playlists ?? []).reduce((sum, pl, idx) => sum + effectiveWriteCount(idx, pl), 0),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [preview, drafts, includeFallback],
  );

  const replaceBlockedReason = useMemo(() => {
    if (!preview || conflict !== 'replace') return '';
    for (let idx = 0; idx < preview.playlists.length; idx++) {
      const pl = preview.playlists[idx];
      if (pl.is_favorites || !pl.existing_id) continue;
      const curName = ((names[idx] ?? pl.name).trim() || pl.name).toLowerCase();
      if (curName !== pl.name.trim().toLowerCase()) continue;
      const n = effectiveWriteCount(idx, pl);
      if (n === 0) return `「${pl.name}」没有勾选可写入的曲目，禁止覆盖原歌单`;
      if (n > 2000) return `「${pl.name}」选中 ${n} 首，超过单歌单 2000 首上限，禁止覆盖以防截断`;
    }
    return '';
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [preview, conflict, drafts, includeFallback, names]);

  const patchDraft = (plIdx: number, it: ImportPreviewItem, patch: Partial<ItemDraft>) => {
    const k = keyOf(plIdx, it.index);
    setDrafts((prev) => ({ ...prev, [k]: { ...draftOf(plIdx, it), ...patch } }));
  };

  const bulkSelect = (mode: 'all' | 'library') => {
    if (!curPl) return;
    setDrafts((prev) => {
      const next = { ...prev };
      for (const it of curPl.items) {
        const cur = prev[keyOf(activeIdx, it.index)] ?? { skip: it.status === 'unmatched', trackID: it.track_id };
        const keep = mode === 'all' ? it.status !== 'unmatched' : (it.status === 'library' || it.status === 'online');
        next[keyOf(activeIdx, it.index)] = { ...cur, skip: !keep };
      }
      return next;
    });
  };

  const runCommit = async () => {
    if (!preview || replaceBlockedReason || totalEffectiveCount === 0) return;
    setBusy('commit');
    setError('');
    try {
      const payload = preview.playlists.map((pl, plIdx) => {
        const finalName = (names[plIdx] ?? pl.name).trim() || pl.name;
        const sameNameAsPreview = finalName.toLowerCase() === pl.name.trim().toLowerCase();
        return {
          name: finalName,
          is_favorites: pl.is_favorites,
          expected_id: sameNameAsPreview && pl.existing_id ? pl.existing_id : undefined,
          expected_hash: sameNameAsPreview && pl.existing_hash ? pl.existing_hash : undefined,
          items: pl.items.map((it): ImportCommitItem => {
            const d = draftOf(plIdx, it);
            return {
              track_id: d.trackID || undefined,
              online_key: !d.trackID ? it.online_key : undefined,
              title: it.matched_title || it.raw_title,
              artist: it.matched_artist || it.raw_artist,
              album: it.matched_album || it.raw_album,
              duration_ms: it.duration_ms,
              skip: d.skip,
            };
          }),
        };
      });
      // 如果用户改了歌单名或已无预检确认的冲突目标，禁止沿用旧的 replace 覆盖策略
      const effectiveConflict = hasConflict ? conflict : (conflict === 'replace' ? 'merge' : conflict);
      const res = await api.commitPlaylistImport({
        conflict: effectiveConflict,
        include_fallback: includeFallback,
        playlists: payload,
      });
      setResult(res);
      listsChanged();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '导入落库失败');
    } finally {
      setBusy('');
    }
  };

  const curPl = preview?.playlists[activeIdx];
  const visibleItems = useMemo(() => {
    if (!curPl) return [];
    if (itemFilter === 'all') return curPl.items;
    if (itemFilter === 'library') return curPl.items.filter((x) => x.status === 'library' || x.status === 'online');
    return curPl.items.filter((x) => x.status === itemFilter);
  }, [curPl, itemFilter]);

  const stepNum = result ? 3 : preview ? 2 : 1;

  return (
    <Sheet title={result ? '导入完成' : '导入歌单'} className="sheet-wide" onClose={onClose}>
      <div className="pt-wrap">
        {!result && (
          <div className="pt-steps" aria-label="导入步骤">
            <span className={stepNum === 1 ? 'is-now' : 'is-done'}><i>1</i>选择内容</span>
            <span className="pt-step-line" aria-hidden="true" />
            <span className={stepNum === 2 ? 'is-now' : ''}><i>2</i>预检与确认</span>
          </div>
        )}

        {result ? (
          <div className="pt-done">
            <ul className="pt-done-list">
              {result.imported.map((r) => (
                <li key={r.id + r.name}>
                  <b>{r.name}</b>
                  <small>
                    {r.action === 'created' ? '已新建' : r.action === 'merged' ? '已合并去重' : r.action === 'replaced' ? '已覆盖替换' : r.action === 'copied' ? '已建副本' : '已合入收藏'}
                    {' · '}写入 <em className="num">{r.added}</em> 首{r.skipped > 0 ? `，跳过 ${r.skipped} 首` : ''}
                  </small>
                  {r.warning && <small className="pt-warn">{r.warning}</small>}
                </li>
              ))}
            </ul>
            <div className="pt-actions">
              <button type="button" className="btn btn-quiet" onClick={onClose}>关闭</button>
              <button
                type="button"
                className="btn btn-primary"
                onClick={() => onImported(result.imported.find((x) => x.id !== 'favorites')?.id)}
              >
                打开歌单
              </button>
            </div>
          </div>
        ) : !preview ? (
          <>
            <div className="lp-seg" role="tablist" aria-label="导入方式">
              <button type="button" role="tab" aria-selected={tab === 'file'} className={`lp-seg-btn${tab === 'file' ? ' is-on' : ''}`} onClick={() => { setTab('file'); setError(''); }}>
                上传文件
              </button>
              <button type="button" role="tab" aria-selected={tab === 'paste'} className={`lp-seg-btn${tab === 'paste' ? ' is-on' : ''}`} onClick={() => { setTab('paste'); setError(''); }}>
                粘贴清单
              </button>
            </div>

            {tab === 'file' ? (
              <div
                className={`pt-drop${dragging ? ' is-drag' : ''}${filename ? ' has-file' : ''}`}
                onDragOver={(e) => { e.preventDefault(); setDragging(true); }}
                onDragLeave={() => setDragging(false)}
                onDrop={onDrop}
                onClick={() => fileRef.current?.click()}
              >
                <input ref={fileRef} type="file" accept=".m3u8,.m3u,.json,.csv,.txt" hidden onChange={onFileChange} />
                <span className="pt-drop-ic" aria-hidden="true">
                  <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
                    <path d="M12 15V4m0 0L8.5 7.5M12 4l3.5 3.5" />
                    <path d="M4 15v2.5A2.5 2.5 0 0 0 6.5 20h11a2.5 2.5 0 0 0 2.5-2.5V15" />
                  </svg>
                </span>
                <b>{filename || '选择或拖入歌单文件'}</b>
                <small>
                  {filename
                    ? `${Math.max(1, Math.round(fileSize / 1024))} KB · 点击可更换文件`
                    : '支持 .m3u8 / .m3u / TrackFerry .json / Spotify·Apple Music .csv / .txt'}
                </small>
              </div>
            ) : (
              <textarea
                className="pt-textarea"
                rows={7}
                value={content}
                onChange={(e) => setContent(e.target.value)}
                placeholder={'每行一首，自动识别多种格式：\n周杰伦 - 晴天\n1. 《后来》 刘若英\nAdele - Hello\n也可直接粘贴 M3U8 / CSV / JSON 原文'}
              />
            )}

            <label className="pt-field">
              <span>歌单名称<em>选填，留空自动识别</em></span>
              <input
                type="text"
                maxLength={40}
                value={playlistName}
                onChange={(e) => setPlaylistName(e.target.value)}
                placeholder="例如：通勤精选"
              />
            </label>

            {error && <p className="field-error" role="alert">{error}</p>}

            <div className="pt-actions">
              <button type="button" className="btn btn-quiet" onClick={onClose}>取消</button>
              <button type="button" className="btn btn-primary" disabled={busy === 'preview' || !content.trim()} onClick={() => void runPreview()}>
                {busy === 'preview' ? '正在四级匹配…' : '解析并预检'}
              </button>
            </div>
          </>
        ) : curPl ? (
          <>
            <div className="pt-meta-line">
              <span>已识别为 <b>{FORMAT_LABELS[preview.detected_format] ?? preview.detected_format}</b></span>
              {preview.playlists.length > 1 && <span>· 共 {preview.playlists.length} 张歌单</span>}
            </div>

            {preview.playlists.length > 1 && (
              <div className="pt-pl-tabs">
                {preview.playlists.map((p, idx) => (
                  <button
                    key={idx}
                    type="button"
                    className={`lp-seg-btn${activeIdx === idx ? ' is-on' : ''}`}
                    onClick={() => { setActiveIdx(idx); setItemFilter('all'); }}
                  >
                    <span>{names[idx] ?? p.name}</span>
                    <em className="num">{p.stats.total}</em>
                  </button>
                ))}
              </div>
            )}

            {!curPl.is_favorites && (() => {
              const editedName = names[activeIdx] ?? curPl.name;
              const renamed = (editedName.trim() || curPl.name).toLowerCase() !== curPl.name.trim().toLowerCase();
              return (
                <label className="pt-field">
                  <span>
                    目标歌单名
                    {!renamed && curPl.existing_id && <em className="pt-conflict-note">已存在同名歌单（{curPl.existing_count ?? 0} 首）</em>}
                    {renamed && <em className="pt-conflict-note">已改名，将按安全合并方式写入；如需覆盖请返回重新预检</em>}
                  </span>
                  <input
                    type="text"
                    maxLength={40}
                    value={editedName}
                    onChange={(e) => {
                      const nextVal = e.target.value;
                      setNames((prev) => ({ ...prev, [activeIdx]: nextVal }));
                      setConflict((c) => (c === 'replace' ? 'merge' : c));
                    }}
                  />
                </label>
              );
            })()}

            <div className="pt-kpi-strip" aria-label="匹配统计">
              <div><b className="num is-ok">{curPl.stats.matched_library}</b><small>曲库命中</small></div>
              <div><b className="num">{curPl.stats.matched_online}</b><small>在线标识</small></div>
              <div><b className="num is-warn">{curPl.stats.fallback_name}</b><small>在线兜底</small></div>
              <div><b className="num is-mute">{curPl.stats.unmatched}</b><small>未识别</small></div>
            </div>

            <div className="lp-bar">
              <div className="lp-seg" role="tablist">
                {([
                  ['all', '全部', curPl.stats.total],
                  ['library', '命中', curPl.stats.matched_library + curPl.stats.matched_online],
                  ['fallback', '兜底', curPl.stats.fallback_name],
                  ['unmatched', '未识别', curPl.stats.unmatched],
                ] as const).map(([k, label, n]) => (
                  <button key={k} type="button" role="tab" aria-selected={itemFilter === k} className={`lp-seg-btn${itemFilter === k ? ' is-on' : ''}`} onClick={() => setItemFilter(k)}>
                    <span>{label}</span>
                    <em className="num">{n}</em>
                  </button>
                ))}
              </div>
              <div className="pt-bulk">
                <button type="button" onClick={() => bulkSelect('all')}>全选</button>
                <button type="button" onClick={() => bulkSelect('library')}>仅命中</button>
              </div>
            </div>

            <ul className="pt-list">
              {visibleItems.slice(0, visibleLimit).map((it) => {
                const d = draftOf(activeIdx, it);
                return (
                  <li key={it.index} className={`pt-row is-${it.status}${d.skip ? ' is-skip' : ''}`}>
                    <input
                      type="checkbox"
                      checked={!d.skip}
                      disabled={it.status === 'unmatched'}
                      aria-label={`导入 ${it.matched_title || it.raw_title}`}
                      onChange={(e) => patchDraft(activeIdx, it, { skip: !e.target.checked })}
                    />
                    <div className="pt-row-body">
                      <div className="pt-row-head">
                        <b>{it.matched_title || it.raw_title || it.raw_path || '未知条目'}</b>
                        <span className={`pt-lvl-dot is-${(it.match_level || 'none').toLowerCase()}`}>
                          <i aria-hidden="true" />
                          {it.match_level ? (LEVEL_LABELS[it.match_level] ?? it.match_level) : '未识别'}
                          {it.matched_format ? ` · ${it.matched_format.toUpperCase()}` : ''}
                        </span>
                      </div>
                      <small>{it.matched_artist || it.raw_artist || '未知歌手'}{it.matched_album ? ` · ${it.matched_album}` : ''}</small>
                      {it.alternatives && it.alternatives.length > 0 && (
                        <select
                          className="pt-alt-select"
                          aria-label="切换曲库候选版本"
                          value={String(d.trackID ?? it.track_id ?? '')}
                          onChange={(e) => patchDraft(activeIdx, it, { trackID: Number(e.target.value) })}
                        >
                          <option value={String(it.track_id)}>
                            首选：{it.matched_title} - {it.matched_artist} ({(it.matched_format || '').toUpperCase()})
                          </option>
                          {it.alternatives.map((alt) => (
                            <option key={alt.track_id} value={String(alt.track_id)}>
                              备选：{alt.title} - {alt.artist} ({(alt.format || '').toUpperCase()}{alt.album ? ` · ${alt.album}` : ''})
                            </option>
                          ))}
                        </select>
                      )}
                    </div>
                  </li>
                );
              })}
              {visibleItems.length > visibleLimit && (
                <li className="pt-more-tip">
                  <span>已显示前 {visibleLimit} / 共 {visibleItems.length} 条</span>
                  <button type="button" className="link" onClick={() => setVisibleLimit((n) => n + 200)}>再展开 200 条</button>
                </li>
              )}
            </ul>

            {hasConflict && (
              <div className="pt-conflict">
                <span>同名歌单处理</span>
                <div className="lp-seg">
                  {([
                    ['merge', '合并去重'],
                    ['copy', '新建副本'],
                    ['replace', '覆盖替换'],
                  ] as const).map(([mode, label]) => (
                    <button key={mode} type="button" className={`lp-seg-btn${conflict === mode ? ' is-on' : ''}`} onClick={() => setConflict(mode)}>
                      {label}
                    </button>
                  ))}
                </div>
              </div>
            )}

            <label className="pt-check">
              <input type="checkbox" checked={includeFallback} onChange={(e) => setIncludeFallback(e.target.checked)} />
              <span>保留曲库未找到的歌（在线兜底，日后补进曲库自动点亮）</span>
            </label>

            {(replaceBlockedReason || error) && <p className="field-error" role="alert">{replaceBlockedReason || error}</p>}

            <div className="pt-actions">
              <button type="button" className="btn btn-quiet" disabled={busy === 'commit'} onClick={() => { setPreview(null); setConflict('merge'); setError(''); }}>
                返回上一步
              </button>
              <button
                type="button"
                className="btn btn-primary"
                disabled={busy === 'commit' || !!replaceBlockedReason || totalEffectiveCount === 0}
                onClick={() => void runCommit()}
              >
                {busy === 'commit' ? '正在导入…' : `确认导入（${totalEffectiveCount} 首）`}
              </button>
            </div>
          </>
        ) : null}
      </div>
    </Sheet>
  );
}
