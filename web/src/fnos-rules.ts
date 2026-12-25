// 飞牛 App 1.36 起，应用入口可以铺满整个屏幕，只在右上角留一组按钮（fnos-app/app/ui/config 的
// feature.app）。这时顶栏要让开状态栏和那组按钮。网页没有办法问飞牛「现在是不是铺满的」，只能自己认。

/** 飞牛 App 的版本，写在浏览器标识里：FNAppVer/1.36.0。没写就是 null。 */
export function fnosAppVersion(ua: string): [number, number] | null {
  const m = /FNAppVer\/(\d+)\.(\d+)/.exec(ua);
  return m && [Number(m[1]), Number(m[2])];
}

/** App 里的网页视图，而不是普通浏览器：安卓带 wv 或 Version/4.0，iOS 不带 Safari。 */
export function isWebView(ua: string): boolean {
  if (/Android/.test(ua)) return /; wv\)|Version\/4\.0 Chrome\//.test(ua);
  return /iPhone|iPad|iPod|Macintosh/.test(ua) && /AppleWebKit/.test(ua) && !/Safari\/|Chrome\//.test(ua);
}

/**
 * 从飞牛 App 的应用入口打开、并且铺满了屏幕。标识里写了版本就只看版本；没写才按高度猜：
 * 旧版 App 自己有一条导航栏，网页比屏幕矮一截（状态栏加导航栏，至少 90），那时不用再让。
 */
export function fillsFnosApp(o: { entry: boolean; ua: string; screenHeight: number; height: number }): boolean {
  if (!o.entry) return false;
  const v = fnosAppVersion(o.ua);
  if (v) return v[0] > 1 || (v[0] === 1 && v[1] >= 36);
  return isWebView(o.ua) && o.screenHeight - o.height < 90;
}
