import { test } from 'node:test';
import assert from 'node:assert/strict';
import { BRAND_PRESET_METAS, brandFrameMs, resolveBrandStateWithAssets, type BrandAssetsMap } from '../src/brandModel.ts';

const FAKE_ASSETS: BrandAssetsMap = Object.fromEntries(
  BRAND_PRESET_METAS.map((m) => [
    m.id,
    {
      image: `/assets/${m.id}.webp`,
      mark: `/assets/${m.id}-mark.webp`,
      atlas: `/assets/${m.id}-atlas.webp`,
    },
  ]),
);

test('品牌形象默认使用锦鲤并包含 8 套内置预设', () => {
  assert.equal(BRAND_PRESET_METAS.length, 8);
  const state = resolveBrandStateWithAssets(null, FAKE_ASSETS);
  assert.equal(state.preset, 'koi');
  assert.equal(state.motion, 'swim');
  assert.equal(state.atlasUrl, '/assets/koi-atlas.webp');
});

test('切换到其他预设时关闭摆尾并切至对应素材，未知预设自动回退锦鲤', () => {
  const ferry = resolveBrandStateWithAssets({ preset: 'ferry', custom: false, version: 1 }, FAKE_ASSETS);
  assert.equal(ferry.preset, 'ferry');
  assert.equal(ferry.motion, 'float');
  assert.equal(ferry.atlasUrl, '/assets/ferry-atlas.webp');
  assert.equal(ferry.imageUrl, '/assets/ferry.webp');
  assert.equal(ferry.markUrl, '/assets/ferry-mark.webp');

  const fallback = resolveBrandStateWithAssets({ preset: 'unknown_id', custom: false, version: 0 }, FAKE_ASSETS);
  assert.equal(fallback.preset, 'koi');
});

test('自定义图片仅在存在地址时生效，缺失时安全回退锦鲤', () => {
  const active = resolveBrandStateWithAssets(
    {
      preset: 'custom',
      custom: true,
      version: 123,
      image_url: '/api/brand/image?v=123',
      mark_url: '/api/brand/mark?v=123',
    },
    FAKE_ASSETS,
  );
  assert.equal(active.preset, 'custom');
  assert.equal(active.imageUrl, '/api/brand/image?v=123');
  assert.equal(active.markUrl, '/api/brand/mark?v=123');
  assert.equal(active.atlasUrl, null);

  const missing = resolveBrandStateWithAssets({ preset: 'custom', custom: false, version: 0 }, FAKE_ASSETS);
  assert.equal(missing.preset, 'koi');
});

test('每个内置形象都有独立动画，锦鲤保留状态表情，自定义图不切帧', () => {
  for (const { id, motion } of BRAND_PRESET_METAS) {
    const state = resolveBrandStateWithAssets({ preset: id }, FAKE_ASSETS);
    assert.equal(state.atlasUrl, '/assets/' + id + '-atlas.webp');
    assert.equal(brandFrameMs(id) > 0, motion !== 'swim');
  }
  assert.equal(brandFrameMs('custom'), 0);
  assert.ok(brandFrameMs('soundwave') < brandFrameMs('kitten'));
});
