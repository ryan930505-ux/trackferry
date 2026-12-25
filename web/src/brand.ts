import { useSyncExternalStore } from 'react';
import { api, type BrandConfig } from './api';
import {
  BRAND_PRESET_METAS,
  resolveBrandStateWithAssets,
  type BrandAssetsMap,
  type BrandConfigLike,
  type BrandMotion,
  type BrandState,
} from './brandModel';
import koiImage from './assets/brand/fish.webp';
import koiMark from './assets/brand/fish-mark.webp';
import koiAtlas from './assets/brand/fish-atlas.webp';
import ferryImage from './assets/brand/presets/ferry.webp';
import ferryMark from './assets/brand/presets/ferry-mark.webp';
import ferryAtlas from './assets/brand/presets/ferry-atlas.webp';
import vinylImage from './assets/brand/presets/vinyl.webp';
import vinylMark from './assets/brand/presets/vinyl-mark.webp';
import vinylAtlas from './assets/brand/presets/vinyl-atlas.webp';
import glassNoteImage from './assets/brand/presets/glass_note.webp';
import glassNoteMark from './assets/brand/presets/glass_note-mark.webp';
import glassNoteAtlas from './assets/brand/presets/glass_note-atlas.webp';
import cassetteImage from './assets/brand/presets/cassette.webp';
import cassetteMark from './assets/brand/presets/cassette-mark.webp';
import cassetteAtlas from './assets/brand/presets/cassette-atlas.webp';
import headphonesImage from './assets/brand/presets/headphones.webp';
import headphonesMark from './assets/brand/presets/headphones-mark.webp';
import headphonesAtlas from './assets/brand/presets/headphones-atlas.webp';
import soundwaveImage from './assets/brand/presets/soundwave.webp';
import soundwaveMark from './assets/brand/presets/soundwave-mark.webp';
import soundwaveAtlas from './assets/brand/presets/soundwave-atlas.webp';
import kittenImage from './assets/brand/presets/kitten.webp';
import kittenMark from './assets/brand/presets/kitten-mark.webp';
import kittenAtlas from './assets/brand/presets/kitten-atlas.webp';

export type { BrandMotion, BrandState };

export interface BrandPresetSpec {
  id: string;
  name: string;
  note: string;
  motion: BrandMotion;
  image: string;
  mark: string;
  atlas: string;
}

const BRAND_ASSETS: BrandAssetsMap = {
  koi: { image: koiImage, mark: koiMark, atlas: koiAtlas },
  ferry: { image: ferryImage, mark: ferryMark, atlas: ferryAtlas },
  vinyl: { image: vinylImage, mark: vinylMark, atlas: vinylAtlas },
  glass_note: { image: glassNoteImage, mark: glassNoteMark, atlas: glassNoteAtlas },
  cassette: { image: cassetteImage, mark: cassetteMark, atlas: cassetteAtlas },
  headphones: { image: headphonesImage, mark: headphonesMark, atlas: headphonesAtlas },
  soundwave: { image: soundwaveImage, mark: soundwaveMark, atlas: soundwaveAtlas },
  kitten: { image: kittenImage, mark: kittenMark, atlas: kittenAtlas },
};

export const BRAND_PRESETS: readonly BrandPresetSpec[] = BRAND_PRESET_METAS.map((meta) => ({
  id: meta.id,
  name: meta.name,
  note: meta.note,
  motion: meta.motion,
  image: BRAND_ASSETS[meta.id].image,
  mark: BRAND_ASSETS[meta.id].mark,
  atlas: BRAND_ASSETS[meta.id].atlas,
}));

const STORAGE_KEY = 'tf-brand-cache';

export function resolveBrandState(cfg: BrandConfigLike | null | undefined): BrandState {
  return resolveBrandStateWithAssets(cfg, BRAND_ASSETS);
}

function readCached(): BrandState {
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(STORAGE_KEY) : null;
    if (raw) return resolveBrandState(JSON.parse(raw) as BrandConfigLike);
  } catch { /* ignore */ }
  return resolveBrandState(null);
}

let state: BrandState = readCached();
let revision = 0;
const listeners = new Set<() => void>();

function syncFavicon(url: string) {
  if (typeof document === 'undefined' || !document.head) return;
  let link = document.querySelector<HTMLLinkElement>('link[data-tf-brand-icon]');
  if (!link) {
    link = document.createElement('link');
    link.rel = 'icon';
    link.setAttribute('data-tf-brand-icon', '1');
    document.head.appendChild(link);
  }
  if (link.href !== url) link.href = url;
}

export function applyBrandConfig(cfg: BrandConfig) {
  revision++;
  const next = resolveBrandState(cfg);
  state = next;
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({
      preset: cfg.preset,
      custom: cfg.custom,
      version: cfg.version,
      image_url: cfg.image_url,
      mark_url: cfg.mark_url,
    }));
  } catch { /* ignore */ }
  syncFavicon(next.markUrl);
  listeners.forEach((fn) => fn());
}

export async function refreshBrand(): Promise<BrandState> {
  const request = ++revision;
  try {
    const cfg = await api.brand();
    // 旧请求不能把刚切换的预设覆盖回去。
    if (request === revision) applyBrandConfig(cfg);
  } catch { /* 旧服务端无 /api/brand 时安静保留默认锦鲤 */ }
  return state;
}

export function getBrandState(): BrandState {
  return state;
}

export function subscribeBrand(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function useBrand(): BrandState {
  return useSyncExternalStore(subscribeBrand, getBrandState, getBrandState);
}

if (typeof window !== 'undefined') {
  if (state.preset !== 'koi') syncFavicon(state.markUrl);
  void refreshBrand();
  document.addEventListener('visibilitychange', () => { if (!document.hidden) void refreshBrand(); });
}
