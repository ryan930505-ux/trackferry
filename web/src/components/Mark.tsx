import { useBrand } from '../brand';
import word from '../assets/brand/wordmark.svg';

export function Brand() {
  const { markUrl } = useBrand();
  return <><img className="brand-fish" src={markUrl} alt="" width={44} height={44} /><img className="brand-word" src={word} alt="" width={118} height={26} /></>;
}
