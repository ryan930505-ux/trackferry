import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { api, ApiError, type NonMusicWords, type Reading } from '../api';
import { Setting, type Light } from './Setting';

const QUICK_SUGGESTIONS = ['米小圈', '小猪佩奇', '凯叔', '汪汪队', '宝宝巴士', '喜马拉雅'];

function splitWords(raw: string): string[] {
  return raw
    .split(/[\n,，、;；]+/)
    .map((s) => s.trim())
    .filter(Boolean);
}

/** 非音乐放行关键词白名单：命中后不接管，直接放行给小爱原生处理（#84）。 */
export function NonMusicCard({ onLight }: { onLight?: (l: Light) => void }) {
  const [data, setData] = useState<NonMusicWords | null>(null);
  const [draft, setDraft] = useState('');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState('');
  const [okTip, setOkTip] = useState('');
  const [showBuiltin, setShowBuiltin] = useState(false);
  const [tryText, setTryText] = useState('');
  const [tryRes, setTryRes] = useState<Reading | null>(null);
  const [trying, setTrying] = useState(false);

  useEffect(() => {
    let alive = true;
    api.nonMusicWords().then((d) => {
      if (!alive) return;
      setData(d);
      onLight?.(d.custom.length > 0 ? 'ok' : 'off');
    }).catch(() => {});
    return () => { alive = false; };
  }, [onLight]);

  const builtinSet = useMemo(() => new Set((data?.builtin ?? []).map((w) => w.toLowerCase())), [data]);
  const customSet = useMemo(() => new Set((data?.custom ?? []).map((w) => w.toLowerCase())), [data]);

  const persist = async (nextWords: string[], tip: string) => {
    setSaving(true);
    setErr('');
    setOkTip('');
    try {
      const saved = await api.saveNonMusicWords(nextWords);
      setData(saved);
      onLight?.(saved.custom.length > 0 ? 'ok' : 'off');
      setOkTip(tip);
    } catch (e) {
      setErr(e instanceof ApiError ? e.message : '保存失败');
    } finally {
      setSaving(false);
    }
  };

  const addRaw = (raw: string) => {
    if (!data) return;
    const incoming = splitWords(raw);
    if (incoming.length === 0) return;
    const tooLong = incoming.filter((w) => [...w].length > 32);
    const valid = incoming.filter((w) => [...w].length <= 32);
    if (valid.length === 0) {
      setErr('单个关键词不能超过 32 个字');
      return;
    }
    const merged = [...data.custom];
    let added = 0;
    let skippedBuiltin = 0;
    for (const w of valid) {
      const k = w.toLowerCase();
      if (builtinSet.has(k)) { skippedBuiltin++; continue; }
      if (merged.some((x) => x.toLowerCase() === k)) continue;
      merged.push(w);
      added++;
    }
    if (added === 0) {
      setOkTip(skippedBuiltin > 0 ? '这些词已在内置放行词中，无需重复添加' : '已在放行列表中');
      if (tooLong.length > 0) setErr(`已忽略超过 32 字的词条（${tooLong.length} 个）`);
      return;
    }
    const prevCount = data.custom.length;
    setSaving(true);
    setErr(tooLong.length > 0 ? `已忽略超过 32 字的词条（${tooLong.length} 个）` : '');
    setOkTip('');
    api.saveNonMusicWords(merged).then((saved) => {
      setData(saved);
      onLight?.(saved.custom.length > 0 ? 'ok' : 'off');
      const actualAdded = Math.max(0, saved.custom.length - prevCount);
      setDraft('');
      setOkTip(actualAdded > 0 ? `已加入 ${actualAdded} 个放行词，立刻生效` : '放行词已更新');
    }).catch((e) => {
      setErr(e instanceof ApiError ? e.message : '保存失败');
    }).finally(() => {
      setSaving(false);
    });
  };

  const onSubmit = (e: FormEvent) => {
    e.preventDefault();
    addRaw(draft);
  };

  const removeWord = (word: string) => {
    if (!data) return;
    void persist(data.custom.filter((w) => w !== word), `已移出“${word}”`);
  };

  const runTry = async (e: FormEvent) => {
    e.preventDefault();
    const q = tryText.trim();
    if (!q) return;
    setTrying(true);
    try {
      setTryRes(await api.explain(q));
    } catch {
      setTryRes(null);
    } finally {
      setTrying(false);
    }
  };

  const count = data?.custom.length ?? 0;
  const stateText = count > 0 ? `已添 ${count} 个` : '仅内置词';

  return (
    <Setting
      id="non-music"
      icon={
        <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M4 6h16M7 12h10M10 18h4" />
        </svg>
      }
      title="非音乐放行词"
      light={count > 0 ? 'ok' : 'off'}
      state={stateText}
      says="命中关键词的普通点播直接交给小爱原生处理（明确说“歌单/专辑/文件夹”时仍优先匹配曲库列表）"
    >
      <form className="nm-add" onSubmit={onSubmit}>
        <input
          type="text"
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          placeholder="输入关键词（支持逗号/顿号批量添加，如：米小圈、小猪佩奇、凯叔）"
          disabled={saving || !data}
          aria-label="新增非音乐放行关键词"
        />
        <button className="btn btn-primary" type="submit" disabled={saving || !draft.trim() || !data}>
          {saving ? '保存中…' : '添加'}
        </button>
      </form>

      <div className="nm-suggest" aria-label="常用儿童与非音乐 IP 快捷添加">
        <span className="nm-label">常用快捷：</span>
        {QUICK_SUGGESTIONS.map((w) => {
          const exists = customSet.has(w.toLowerCase()) || builtinSet.has(w.toLowerCase());
          return (
            <button
              key={w}
              type="button"
              className={`nm-chip nm-chip-add${exists ? ' is-added' : ''}`}
              disabled={saving || exists || !data}
              onClick={() => addRaw(w)}
            >
              {exists ? `✓ ${w}` : `+ ${w}`}
            </button>
          );
        })}
      </div>

      {data && (
        <div className="nm-list-wrap">
          <div className="nm-head">
            <span>自定义放行词（{data.custom.length} / {data.max}）</span>
            {data.custom.length > 0 && (
              <button
                type="button"
                className="link"
                disabled={saving}
                onClick={() => void persist([], '已清空自定义放行词')}
              >
                清空全部
              </button>
            )}
          </div>
          {data.custom.length === 0 ? (
            <p className="hint nm-empty">还没有自定义放行词；比如家里小朋友常喊「播放米小圈上学记」，把「米小圈」加进来即可直接放行给小爱。</p>
          ) : (
            <ul className="nm-chips">
              {data.custom.map((w) => (
                <li key={w} className="nm-chip">
                  <span>{w}</span>
                  <button
                    type="button"
                    className="nm-del"
                    aria-label={`移除 ${w}`}
                    disabled={saving}
                    onClick={() => removeWord(w)}
                  >
                    ×
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}

      {err && <p className="field-error" role="alert">{err}</p>}
      {okTip && <p className="hint nm-ok">{okTip}</p>}

      <form className="nm-try" onSubmit={runTry}>
        <input
          type="text"
          value={tryText}
          onChange={(e) => setTryText(e.target.value)}
          placeholder="试一句验证效果，例如：播放米小圈上学记"
          aria-label="测试放行词效果"
        />
        <button className="btn btn-quiet" type="submit" disabled={trying || !tryText.trim()}>
          {trying ? '验证中…' : '试一句'}
        </button>
      </form>
      {tryRes && (
        <p className={`nm-verdict${tryRes.why === 'not_music' ? ' is-pass' : ''}`}>
          {tryRes.why === 'not_music'
            ? `已放行给小爱：命中关键词「${tryRes.word || '非音乐'}」`
            : tryRes.why === 'no_verb'
              ? '未触发点歌：没有「播放 / 我想听」等点歌动词，交给小爱'
              : `会被 TrackFerry 接管（识别为 ${tryRes.title || tryRes.artist || tryRes.why}）`}
        </p>
      )}

      {data && (
        <div className="nm-builtin">
          <button type="button" className="link" onClick={() => setShowBuiltin((v) => !v)}>
            {showBuiltin ? '收起内置放行词' : `查看 ${data.builtin.length} 个内置放行词`}
          </button>
          {showBuiltin && (
            <p className="nm-builtin-words">{data.builtin.join(' · ')}</p>
          )}
        </div>
      )}
    </Setting>
  );
}
