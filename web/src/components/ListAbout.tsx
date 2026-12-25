import type { ListAbout as About } from '../api';
import './list-about.css';

/** 列表的来历：标题下一行说怎么来的，点开看歌从哪来、为什么这么排。文字由服务端统一写，各端一致。 */
export function ListAbout({ about }: { about?: About | null }) {
  if (!about?.summary) return null;
  if (!about.points?.length) return <p className="list-about"><span>{about.summary}</span></p>;
  return (
    <details className="list-about">
      <summary><span>{about.summary}</span><span className="list-about-more">怎么来的</span></summary>
      <ul>{about.points.map((p) => <li key={p}>{p}</li>)}</ul>
    </details>
  );
}
