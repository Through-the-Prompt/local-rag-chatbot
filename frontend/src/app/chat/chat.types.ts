/** One document chunk the backend searched, as it sends it in its AG-UI state. */
export interface Source {
  n: number;
  title: string;
  section: string;
  url: string;
  score: number;
  /** True once the finished answer cites it as [n]. */
  cited: boolean;
}

export type TurnState = 'searching' | 'answering' | 'done' | 'stopped' | 'error';

/** A question and everything we know about its answer so far. */
export interface Turn {
  id: string;
  question: string;
  answer: string;
  sources: Source[];
  state: TurnState;
  error?: string;
}
