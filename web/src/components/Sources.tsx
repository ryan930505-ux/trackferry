import { useCallback, useEffect, useState } from 'react';
import { api, ApiError, type CacheStatus, type FillStatus, type Quality, type SourceHealth } from '../api';
import { clock } from '../copy';
import { size } from './Storage';
import { openSetting, Setting, WavesIcon, type Light } from './Setting';
import { Netease } from './Netease';
import { Lx } from './Lx';
import { SourceIcon } from './SourceIcon';
import { ms, stopLabel } from '../route';



export function Sources({ onLight }: { onLight: (l: Light) => void }) {
  const [sources, setSources] = useState<SourceHealth[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [quality, setQuality] = useState<Quality | null>(null);
  const [fill, setFill] = useState<FillStatus | null>(null);
  const load = useCallback(() => api.library().then((r) => { setSources(r.sources ?? []); setQuality(r.quality ?? null); setFill(r.fill ?? null); }).catch((e) => setError((e as ApiError).message)), []);
  useEffect(() => { load(); }, [load]);
  const [lxFirst, setLxFirst] = useState<boolean | null>(null);
  useEffect(() => { api.lxFirst().then((r) => setLxFirst(r.lx_first)).catch(() => {}); }, []);
  const set = async (s: SourceHealth, on: boolean) => {
    try {
      setSources((await api.setSource(s.source, on)).sources);
      setError(null);
    } catch (e) {
      setError((e as ApiError).message);
    }
  };
  // 音源按列出的顺序被询问，排在前面的优先；移动后立即保存，失败时拉回服务端顺序。
  const move = async (from: number, to: number) => {
    if (to < 0 || to >= sources.length || from === to) return;
    const next = [...sources];
    const [moved] = next.splice(from, 1);
    next.splice(to, 0, moved);
    setSources(next);
    try {
      setSources((await api.setSourceOrder(next.map((x) => x.source))).sources);
      setError(null);
    } catch (e) {
      setError((e as ApiError).message);
      load();
    }
  };
  const [cache, setCache] = useState<CacheStatus | null>(null);
  useEffect(() => { api.cache().then(setCache).catch(() => {}); }, []); // not there: nothing to show
  const on = sources.filter((s) => s.enabled).length;
  const down = (s: SourceHealth) => s.enabled && (s.open_until_ms ?? 0) > Date.now();
  const light: Light | null = !sources.length ? null : sources.some(down) ? 'warn' : on ? 'ok' : 'off';
  useEffect(() => { if (light) onLight(light); }, [light, onLight]);
  return (
    <Setting id="sources" icon={<WavesIcon />} title="在线音源" says="曲库没有的歌到这里找，排在前面的优先" light={light ?? 'off'} state={sources.length ? on ? `启用 ${on} 个` : '都关着' : undefined}>
      <ul className="sources">
        {sources.map((s, i) => {
          const all = s.ok + s.failed;
          return (
            <li key={s.source} className={s.enabled ? '' : 'off'}>
              <span className="source-no num" title={i > 0 ? '和上一个换位置' : undefined}>
                {i > 0
                  ? <button type="button" className="source-up" onClick={() => move(i, i - 1)} aria-label={`${stopLabel[s.source]}提前一位`}>↑</button>
                  : <span className="source-first" aria-hidden="true">{i + 1}</span>}
              </span>
              <SourceIcon name={s.source} />
              <span className="source-state"><b>{stopLabel[s.source]}</b>{s.source === 'netease' && s.enabled && !down(s) && !s.last_error ? <Netease /> : <small>{!s.enabled ? '已关闭' : down(s) ? <span className="bad">连续失败，{clock(s.open_until_ms!).slice(0, 5)} 后再试</span> : s.last_at_ms ? `上次 ${clock(s.last_at_ms).slice(0, 5)}` : '启动后还没用过'}{s.last_error && s.enabled ? `，${s.last_error}` : ''}</small>}</span>
              <span className="source-time num">{s.enabled && s.last_at_ms ? ms(s.last_ms) : ''}</span>
              <span className="source-rate">{all > 0 && <><i><i style={{ width: `${s.ok / all * 100}%` }} /></i><small className="num">{s.ok} / {all}</small></>}</span>
              <label className="switch"><input type="checkbox" role="switch" checked={s.enabled} onChange={(e) => set(s, e.target.checked)} aria-label={`使用${stopLabel[s.source]}`} /><span /></label>
            </li>
          );
        })}
      </ul>
      <Lx onSources={setSources} />
      {lxFirst !== null && (
        <div className="kept">
          <div><b>先用在线音源，曲库排第二</b><small>{lxFirst
            ? '点歌先问洛雪等在线源，没有再查曲库；同一首两边都有时放在线版'
            : '先查曲库，曲库没有才去在线源；本地有的歌放本地，更快'}</small></div>
          <label className="switch"><input type="checkbox" role="switch" checked={lxFirst} aria-label="先用在线音源，曲库排第二" onChange={async (e) => {
            const on = e.target.checked;
            setLxFirst(on);
            try { setLxFirst((await api.setLxFirst(on)).lx_first); setError(null); }
            catch (err) { setError((err as ApiError).message); }
          }} /><span /></label>
        </div>
      )}
      {quality && (
        <div className="kept">
          <div><b>在线音质</b><small>{quality === 'high' ? '要最高' : '省流量'}。和本机播放器、音箱的音质放在一起，在“音质”里改</small></div>
          <button className="btn btn-small btn-quiet" onClick={() => { openSetting('quality'); requestAnimationFrame(() => document.getElementById('set-quality')?.scrollIntoView({ behavior: 'smooth', block: 'start' })); }}>去改</button>
        </div>
      )}
      {fill && (
        <div className="kept">
          <div><b>补全封面和歌词</b><small>{fill.on
            ? `到开着的平台上找同一首的封面和歌词${fill.running ? `，正在找，还剩 ${fill.left.toLocaleString('zh-CN')} 张专辑` : fill.missing ? `，还有 ${fill.missing.toLocaleString('zh-CN')} 首没有封面` : '，曲库都有封面了'}`
            : '关着：缺的封面显示占位图'}</small></div>
          <label className="switch"><input type="checkbox" role="switch" checked={fill.on} aria-label="补全封面和歌词" onChange={async (e) => {
            const on = e.target.checked;
            try { setFill((await api.setFill(on)).fill); } catch (err) { setError((err as ApiError).message); }
          }} /><span /></label>
        </div>
      )}
      {cache && (
        <div className="kept">
          <div><b>听过的歌留一份</b><small>{cache.on ? <>已存 <span className="num">{cache.songs}</span> 首，{size(cache.bytes)}{cache.fallback ? '；选的位置写不进去，暂放在另一处' : ''}</> : '关着：每次都从线上取'}</small></div>
          <span className="kept-acts">
          <button className="btn btn-small btn-quiet" onClick={() => { openSetting('storage'); requestAnimationFrame(() => document.getElementById('set-storage')?.scrollIntoView({ behavior: 'smooth', block: 'start' })); }}>去看看</button>
          <label className="switch"><input type="checkbox" role="switch" checked={cache.on} aria-label="听过的歌留一份" onChange={async (e) => {
            const on = e.target.checked;
            try { setCache(await api.setCacheSongs(on)); } catch (err) { setError((err as ApiError).message); }
          }} /><span /></label>
          </span>
        </div>
      )}
      {error && <p className="field-error">{error}</p>}
    </Setting>
  );
}
