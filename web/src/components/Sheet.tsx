import { useLayoutEffect, useRef, type ReactNode } from 'react';
import { createPortal } from 'react-dom';

let locks = 0;
/** Keeps the page underneath from scrolling while any dialog is up, whichever of them closes first. */
export function lockScroll() {
  if (!locks++) document.documentElement.style.overflow = 'hidden';
  return () => { if (!--locks) document.documentElement.style.overflow = ''; };
}

/** MV 在页面里转成横着的时候，盖在上面的对话框也跟着转（见 mv.css），往下拉就成了屏幕上的往左。 */
const turned = () => 'turned' in document.documentElement.dataset;
const pulled = (e: React.PointerEvent, from: { x: number; y: number }) => turned() ? from.x - e.clientX : e.clientY - from.y;

/** Comes up from the bottom of a phone, stands in the middle of a desktop. A pull down closes it. */
export function Sheet({ title, onClose, children, footer, className = '' }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode; className?: string }) {
  const box = useRef<HTMLDialogElement>(null);
  const pull = useRef<{ x: number; y: number; id: number } | null>(null);
  useLayoutEffect(() => {
    const dialog = box.current!;
    dialog.showModal();
    const unlock = lockScroll();
    // 从 DOM 移除前先关闭，浏览器才会把焦点还给打开它的按钮。
    return () => { dialog.close(); unlock(); };
  }, []);
  const move = (e: React.PointerEvent) => {
    if (pull.current?.id !== e.pointerId) return;
    const by = Math.max(0, pulled(e, pull.current));
    box.current!.style.translate = turned() ? `${-by}px 0` : `0 ${by}px`;
  };
  const drop = (e: React.PointerEvent) => {
    if (pull.current?.id !== e.pointerId) return;
    const by = e.type === 'pointercancel' ? 0 : pulled(e, pull.current);
    pull.current = null;
    if (by > 80) onClose();
    else box.current!.style.translate = '';
  };
  return createPortal(
    <dialog ref={box} className={`sheet glass ${className}`} aria-label={title} onCancel={(e) => { e.preventDefault(); onClose(); }} onClick={(e) => { if (e.target === box.current) onClose(); }}>
      <div className="sheet-in">
        <header className="sheet-head" onPointerDown={(e) => { if ((e.target as Element).closest('button')) return; pull.current = { x: e.clientX, y: e.clientY, id: e.pointerId }; e.currentTarget.setPointerCapture(e.pointerId); }} onPointerMove={move} onPointerUp={drop} onPointerCancel={drop}>
          <h2>{title}</h2><button type="button" className="sheet-x" onClick={onClose} aria-label="关闭"><svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true"><path d="M2 2l12 12M14 2L2 14" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /></svg></button>
        </header>
        <div className="sheet-body">{children}</div>
        {footer}
      </div>
    </dialog>, document.body);
}
