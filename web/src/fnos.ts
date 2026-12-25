import { fillsFnosApp } from './fnos-rules.ts';

const key = 'tf.fnos';
const url = new URL(location.href);
let entry = false;
try {
  if (url.searchParams.has('fnos')) sessionStorage.setItem(key, '1');
  entry = sessionStorage.getItem(key) === '1';
} catch { entry = url.searchParams.has('fnos'); }
if (url.searchParams.has('fnos')) {
  url.searchParams.delete('fnos');
  history.replaceState(history.state, '', url.pathname + url.search + url.hash);
}

const onScroll = () => document.documentElement.classList.toggle('fnos-scrolled', scrollY > 8);
let watchingScroll = false;

// 只在打开和窗口宽度变化时重判：弹出键盘只改高度，不能触发，顶栏不能跳。
// in-fnos 是铺满了；fnos-row 是其中手机竖着的，顶栏和飞牛的按钮组排在同一行（fnos.css）。
function settle() {
  const wide = innerWidth > innerHeight;
  const sides = [screen.width, screen.height];
  const screenHeight = wide ? Math.min(...sides) : Math.max(...sides);
  const fills = fillsFnosApp({ entry, ua: navigator.userAgent, screenHeight, height: innerHeight });
  const row = fills && !wide && innerWidth <= 760;
  document.documentElement.classList.toggle('in-fnos', fills);
  document.documentElement.classList.toggle('fnos-row', row);
  if (row) {
    onScroll();
    if (!watchingScroll) {
      addEventListener('scroll', onScroll, { passive: true });
      watchingScroll = true;
    }
  } else {
    if (watchingScroll) {
      removeEventListener('scroll', onScroll);
      watchingScroll = false;
    }
    document.documentElement.classList.remove('fnos-scrolled');
  }
}

let width = innerWidth;
settle();
if (entry) {
  addEventListener('resize', () => {
    if (innerWidth === width) return;
    width = innerWidth;
    settle();
  });
}
