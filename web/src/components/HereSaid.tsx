import { useEffect } from 'react';
import { here, useHere } from '../here';
import { useToast } from './Toast';

/** What went wrong with a song of this device, and that a list put aside can be had back, on any page. */
export function HereSaid() {
  const { said } = useHere();
  const [toast, say] = useToast();
  useEffect(() => {
    if (!said) return;
    const { text, back } = said;
    say(back ? { tone: 'ok', text, act: { label: '放回', run: () => { here.back(back).catch((e: Error) => say({ tone: 'bad', text: e.message })); } } } : { tone: 'bad', text });
  }, [said]); // eslint-disable-line react-hooks/exhaustive-deps
  return toast;
}
