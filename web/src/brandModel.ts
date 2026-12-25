export type BrandMotion = 'swim' | 'float' | 'pulse';

export interface BrandPresetMeta {
  id: string;
  name: string;
  note: string;
  motion: BrandMotion;
}

export interface BrandAssetsMap {
  [id: string]: {
    image: string;
    mark: string;
    atlas: string;
  };
}

export interface BrandConfigLike {
  preset?: string;
  custom?: boolean;
  version?: number;
  image_url?: string;
  mark_url?: string;
}

export interface BrandState {
  preset: string;
  custom: boolean;
  version: number;
  imageUrl: string;
  markUrl: string;
  atlasUrl: string | null;
  motion: BrandMotion;
  customImageUrl: string;
  customMarkUrl: string;
  label: string;
}

export const BRAND_PRESET_METAS: readonly BrandPresetMeta[] = [
  { id: 'koi', name: '锦鲤', note: '水彩锦鲤轻轻摆尾', motion: 'swim' },
  { id: 'ferry', name: '青瓷渡舟', note: '纸船随水波轻摇', motion: 'float' },
  { id: 'vinyl', name: '黑胶唱盘', note: '光沿着唱片转动', motion: 'float' },
  { id: 'glass_note', name: '液态琉璃', note: '暖光流过透明音符', motion: 'float' },
  { id: 'cassette', name: '透明卡带', note: '两只卷轴一起转动', motion: 'float' },
  { id: 'headphones', name: '头戴耳机', note: '耳罩交替亮起青橙光', motion: 'float' },
  { id: 'soundwave', name: '琉璃声波', note: '五根玻璃柱交错起伏', motion: 'pulse' },
  { id: 'kitten', name: '听歌小猫', note: '小猫点头，尾巴轻卷', motion: 'float' },
] as const;

export function presetMetaById(id: string): BrandPresetMeta {
  return BRAND_PRESET_METAS.find((p) => p.id === id) ?? BRAND_PRESET_METAS[0];
}

/** 锦鲤按状态切换表情，其余内置形象从左到右、从上到下循环。 */
export function brandFrameMs(preset: string): number {
  switch (preset) {
    case 'ferry': case 'kitten': return 520;
    case 'vinyl': case 'cassette': return 280;
    case 'glass_note': case 'headphones': return 360;
    case 'soundwave': return 180;
    default: return 0;
  }
}

export function resolveBrandStateWithAssets(
  cfg: BrandConfigLike | null | undefined,
  assets: BrandAssetsMap,
): BrandState {
  const custom = Boolean(cfg?.custom && cfg?.image_url);
  const customImageUrl = custom ? (cfg?.image_url ?? '') : '';
  const customMarkUrl = custom ? (cfg?.mark_url || cfg?.image_url || '') : '';
  const version = typeof cfg?.version === 'number' ? cfg.version : 0;
  if (cfg?.preset === 'custom' && custom) {
    return {
      preset: 'custom',
      custom: true,
      version,
      imageUrl: customImageUrl,
      markUrl: customMarkUrl,
      atlasUrl: null,
      motion: 'float',
      customImageUrl,
      customMarkUrl,
      label: '自定义图片',
    };
  }
  const meta = presetMetaById(cfg?.preset ?? 'koi');
  const asset = assets[meta.id] ?? assets.koi;
  return {
    preset: meta.id,
    custom,
    version,
    imageUrl: asset?.image ?? '',
    markUrl: asset?.mark ?? '',
    atlasUrl: asset?.atlas ?? null,
    motion: meta.motion,
    customImageUrl,
    customMarkUrl,
    label: meta.name,
  };
}
