import { chromium } from 'playwright';

// 默认的无界面 Chromium 在 Apple 芯片上使用 SwiftShader。只在探测到硬件合成时启用 Metal。
export async function launchBrowser() {
  if (process.platform !== 'darwin' || process.arch !== 'arm64') return chromium.launch();
  let browser;
  try {
    browser = await chromium.launch({ args: ['--use-angle=metal', '--enable-gpu'] });
    const session = await browser.newBrowserCDPSession();
    const { gpu } = await session.send('SystemInfo.getInfo');
    await session.detach();
    if (gpu.featureStatus.gpu_compositing === 'enabled' && gpu.auxAttributes.glRenderer.includes('Metal Renderer')) return browser;
  } catch (error) {
    console.warn('探测 Metal 失败，使用默认渲染方式', error.message);
  }
  try { await browser?.close(); } catch { /* 探测会话关闭失败也要继续回退。 */ }
  return chromium.launch();
}

// 同一演示服只并行两个独立的只读会话，写入和交互仍串行。
export async function inPairs(items, check) {
  for (let i = 0; i < items.length; i += 2) {
    const results = await Promise.allSettled(items.slice(i, i + 2).map(async (item) => check(item)));
    const errors = results.filter((r) => r.status === 'rejected').map((r) => r.reason);
    if (errors.length === 1) throw errors[0];
    // parity.mjs 只打印 message，两个原因也要写进消息。
    if (errors.length > 1) throw new AggregateError(errors, errors.map(String).join('\n'));
  }
}
