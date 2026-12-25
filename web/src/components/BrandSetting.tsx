import { useEffect, useRef, useState, type ChangeEvent, type PointerEvent } from 'react';
import { api, type ApiError } from '../api';
import { applyBrandConfig, BRAND_PRESETS, refreshBrand, useBrand } from '../brand';
import { Setting } from './Setting';
import { Fish } from './Fish';
import { Sheet } from './Sheet';
import './brand-setting.css';

const CROP_VIEW = 220;
const EXPORT_SIZE = 512;

function BrandSettingIcon() {
  return (
    <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <circle cx="12" cy="12" r="8.5" />
      <path d="M8.5 14.5c1.5-2 3.5-3 7-3M14.5 9.2h.01" />
    </svg>
  );
}

/** 管理员统一配置全站及各客户端的界面形象（8 套预设 + 512×512 自定义透明图裁切）。 */
export function BrandSetting() {
  const brand = useBrand();
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  // 裁切弹层状态
  const [cropFile, setCropFile] = useState<File | null>(null);
  const [cropImg, setCropImg] = useState<ImageBitmap | null>(null);
  const [zoom, setZoom] = useState(1);
  const [offset, setOffset] = useState({ x: 0, y: 0 });
  const drag = useRef<{ id: number; sx: number; sy: number; ox: number; oy: number } | null>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);

  useEffect(() => { void refreshBrand(); }, []);

  useEffect(() => {
    if (!cropFile) return;
    // 直接解码本地文件，预览不依赖网页安全策略禁止的 blob: 图片地址。
    let live = true;
    let decoded: ImageBitmap | undefined;
    createImageBitmap(cropFile).then(img => {
      if (!live) { img.close(); return; }
      decoded = img;
      setCropImg(img);
      setZoom(1);
      setOffset({ x: 0, y: 0 });
    }, () => {
      if (!live) return;
      setMsg({ ok: false, text: '读不到这张图片，请换一张 PNG 或 WebP 试试' });
      setCropFile(null);
    });
    return () => { live = false; decoded?.close(); };
  }, [cropFile]);

  useEffect(() => {
    const cv = canvasRef.current;
    if (!cv || !cropImg) return;
    const g = cv.getContext('2d');
    if (!g) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const px = Math.round(CROP_VIEW * dpr);
    if (cv.width !== px) cv.width = cv.height = px;
    g.clearRect(0, 0, px, px);
    drawCropped(g, cropImg, px, zoom, offset.x * dpr, offset.y * dpr);
  }, [cropImg, zoom, offset]);

  const closeCrop = () => {
    drag.current = null;
    setCropFile(null);
    setCropImg(null);
  };

  const pickPreset = async (id: string) => {
    if (busy || id === brand.preset) return;
    setBusy(true);
    setMsg(null);
    try {
      const cfg = await api.setBrandPreset(id);
      applyBrandConfig(cfg);
      setMsg({ ok: true, text: `已切换为「${id === 'custom' ? '自定义图片' : (BRAND_PRESETS.find((p) => p.id === id)?.name ?? id)}」，各端将自动同步` });
    } catch (e) {
      setMsg({ ok: false, text: (e as ApiError).message || '切换失败' });
    } finally {
      setBusy(false);
    }
  };

  const onFile = (e: ChangeEvent<HTMLInputElement>) => {
    const f = e.target.files?.[0];
    if (!f) return;
    if (f.size > 10 << 20) {
      setMsg({ ok: false, text: '原图超过 10 MB，请先压缩一下再选' });
      e.target.value = '';
      return;
    }
    setMsg(null);
    e.target.value = '';
    setCropFile(f);
  };

  const onDown = (e: PointerEvent<HTMLDivElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    drag.current = { id: e.pointerId, sx: e.clientX, sy: e.clientY, ox: offset.x, oy: offset.y };
  };

  const onMove = (e: PointerEvent<HTMLDivElement>) => {
    const d = drag.current;
    if (!d || d.id !== e.pointerId) return;
    const lim = CROP_VIEW * 0.65;
    setOffset({
      x: Math.max(-lim, Math.min(lim, d.ox + e.clientX - d.sx)),
      y: Math.max(-lim, Math.min(lim, d.oy + e.clientY - d.sy)),
    });
  };

  const onUp = (e: PointerEvent<HTMLDivElement>) => {
    if (drag.current?.id === e.pointerId) drag.current = null;
  };

  const saveCrop = async () => {
    if (!cropImg || busy) return;
    setBusy(true);
    setMsg(null);
    try {
      const out = document.createElement('canvas');
      out.width = out.height = EXPORT_SIZE;
      const g = out.getContext('2d');
      if (!g) throw new Error('浏览器画布不可用');
      const scale = EXPORT_SIZE / CROP_VIEW;
      drawCropped(g, cropImg, EXPORT_SIZE, zoom, offset.x * scale, offset.y * scale);
      const blob = await new Promise<Blob | null>((resolve) => out.toBlob(resolve, 'image/png'));
      if (!blob) throw new Error('没能导出 PNG 图片');
      const cfg = await api.uploadBrandImage(blob);
      applyBrandConfig(cfg);
      closeCrop();
      setMsg({ ok: true, text: '已保存自定义图标，全家各端将同步更新' });
    } catch (e) {
      setMsg({ ok: false, text: (e as ApiError).message || '上传失败' });
    } finally {
      setBusy(false);
    }
  };

  const removeCustom = async () => {
    if (busy || !brand.custom) return;
    setBusy(true);
    setMsg(null);
    try {
      const cfg = await api.deleteBrandImage();
      applyBrandConfig(cfg);
      setMsg({ ok: true, text: '已删除自定义图片' });
    } catch (e) {
      setMsg({ ok: false, text: (e as ApiError).message || '删除失败' });
    } finally {
      setBusy(false);
    }
  };

  return (
    <Setting id="brand" icon={<BrandSettingIcon />} title="界面形象" state={brand.label} light="ok"
      says="管理员选一次，全家共用。播放时，进度条上的形象也会动。">
      <div className="brand-grid" role="radiogroup" aria-label="界面形象预设">
        {BRAND_PRESETS.map((p) => {
          const on = brand.preset === p.id;
          return (
            <button key={p.id} type="button" role="radio" aria-checked={on} disabled={busy}
              className={`brand-card${on ? ' on' : ''}`} onClick={() => void pickPreset(p.id)}>
              <span className="brand-thumb">{on ? <Fish /> : <img src={p.image} alt="" loading="lazy" />}</span>
              <b>{p.name}</b>
              <small>{p.note}</small>
            </button>
          );
        })}
        {brand.custom && (
          <button type="button" role="radio" aria-checked={brand.preset === 'custom'} disabled={busy}
            className={`brand-card brand-custom${brand.preset === 'custom' ? ' on' : ''}`} onClick={() => void pickPreset('custom')}>
            <span className="brand-thumb"><img src={brand.customImageUrl} alt="" /></span>
            <b>自定义图片</b>
            <small>512×512 透明画布</small>
          </button>
        )}
      </div>

      <div className="st-row brand-upload-row">
        <span>
          <b>自定义图片</b>
          <small>建议用透明底 PNG 或 WebP，可拖动、缩放后再保存。</small>
        </span>
        <div className="brand-actions">
          <input ref={fileRef} type="file" accept="image/png,image/webp,image/*" hidden onChange={onFile} />
          <button type="button" className="btn btn-small" disabled={busy} onClick={() => fileRef.current?.click()}>
            {brand.custom ? '更换图片' : '上传图片'}
          </button>
          {brand.custom && (
            <button type="button" className="btn btn-small btn-quiet" disabled={busy} onClick={() => void removeCustom()}>
              删除
            </button>
          )}
        </div>
      </div>
      {msg && !cropFile && <p role="status" className={msg.ok ? 'ok-text' : 'field-error'}>{msg.text}</p>}

      {cropFile && (
        <Sheet title="调整图标位置与大小" onClose={() => { if (!busy) closeCrop(); }}>
          <div className="brand-crop">
            <p className="muted">拖动图片调整位置，用滑块缩放。保存为 512 × 512 像素。</p>
            <div className="brand-crop-stage" style={{ width: CROP_VIEW, height: CROP_VIEW }}
              onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp}>
              <canvas ref={canvasRef} />
              <i className="brand-crop-safe" aria-hidden="true" />
            </div>
            <label className="brand-crop-zoom">
              <span>缩放</span>
              <input type="range" min={0.5} max={2.4} step={0.02} value={zoom} onChange={(e) => setZoom(Number(e.target.value))} />
              <em className="num">{Math.round(zoom * 100)}%</em>
            </label>
            {msg && !msg.ok && <p className="field-error" role="alert">{msg.text}</p>}
            <div className="brand-crop-acts">
              <button type="button" className="btn btn-small btn-quiet" disabled={busy} onClick={() => { setZoom(1); setOffset({ x: 0, y: 0 }); }}>重置</button>
              <button type="button" className="btn btn-small btn-quiet" disabled={busy} onClick={closeCrop}>取消</button>
              <button type="button" className="btn btn-small btn-primary" disabled={busy || !cropImg} onClick={() => void saveCrop()}>
                {busy ? '保存中…' : '保存并应用'}
              </button>
            </div>
          </div>
        </Sheet>
      )}
    </Setting>
  );
}

function drawCropped(g: CanvasRenderingContext2D, img: ImageBitmap, size: number, zoom: number, ox: number, oy: number) {
  const base = (size * 0.86) / Math.max(img.width, img.height);
  const w = img.width * base * zoom;
  const h = img.height * base * zoom;
  g.imageSmoothingEnabled = true;
  g.imageSmoothingQuality = 'high';
  g.drawImage(img, (size - w) / 2 + ox, (size - h) / 2 + oy, w, h);
}
