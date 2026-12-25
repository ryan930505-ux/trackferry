import { useEffect, useState } from 'react';

/** 向下滚动一定距离后在右下角浮现的玻璃态「回到顶部」按钮，自动避让底部播放栏与导航坞。 */
export function BackToTop({ disabled = false }: { disabled?: boolean }) {
  const [shown, setShown] = useState(false);

  useEffect(() => {
    if (disabled) {
      setShown(false);
      return;
    }
    const update = () => setShown(window.scrollY > 360);
    update();
    window.addEventListener('scroll', update, { passive: true });
    return () => window.removeEventListener('scroll', update);
  }, [disabled]);

  if (disabled) return null;

  const goTop = () => {
    const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    window.scrollTo({ top: 0, behavior: smooth ? 'smooth' : 'auto' });
  };

  return (
    <button
      type="button"
      className={`back-top glass dock-glass${shown ? ' is-shown' : ''}`}
      aria-label="回到顶部"
      title="回到顶部"
      tabIndex={shown ? 0 : -1}
      aria-hidden={!shown}
      onClick={goTop}
    >
      <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M12 19V5" />
        <path d="M6.5 10.5 12 5l5.5 5.5" />
      </svg>
    </button>
  );
}
