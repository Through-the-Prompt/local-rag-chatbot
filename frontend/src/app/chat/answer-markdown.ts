import { Marked, Tokens } from 'marked';
import { Source } from './chat.types';

interface CitationToken extends Tokens.Generic {
  type: 'citation';
  source: Source;
}

/**
 * Renders an answer's Markdown to HTML, turning [n] into a link to source n.
 * Only numbers that match a source become links, and never inside code, where
 * [0] or [1] is usually an array index. The HTML is bound with [innerHTML],
 * which Angular sanitizes: a model's output is untrusted input.
 */
export function renderAnswer(markdown: string, sources: Source[]): string {
  const byNumber = new Map(sources.map((s) => [s.n, s]));
  const marked = new Marked({ gfm: true, async: false });
  marked.use({
    extensions: [
      {
        name: 'citation',
        level: 'inline',
        start: (src: string) => src.match(/\[\d+\]/)?.index,
        tokenizer(src: string): CitationToken | undefined {
          const match = /^\[(\d+)\]/.exec(src);
          const source = match ? byNumber.get(Number(match[1])) : undefined;
          return source ? { type: 'citation', raw: match![0], source } : undefined;
        },
        renderer(token) {
          const s = (token as CitationToken).source;
          return (
            `<a class="cite" href="${escapeAttr(s.url)}" target="_blank" rel="noopener"` +
            ` title="${escapeAttr(`${s.title} › ${s.section}`)}">${s.n}</a>`
          );
        },
      },
    ],
  });
  return marked.parse(markdown) as string;
}

function escapeAttr(value: string): string {
  return value.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}
