import { describe, expect, it } from 'vitest';
import { renderAnswer } from './answer-markdown';
import { source } from './testing';

describe('renderAnswer', () => {
  it('turns [n] into a link to source n', () => {
    const html = renderAnswer('It listens on port 1234 [2].', [source(1), source(2)]);
    expect(html).toContain('<a class="cite" href="https://example.test/2/"');
    expect(html).toContain('title="Running AI locally with LM Studio › Section 2">2</a>');
  });

  it('leaves numbers alone that are no source, and anything inside code', () => {
    const html = renderAnswer('See [7]. Use `choices[1]`:\n\n```python\nreply.choices[1]\n```', [source(1)]);
    expect(html).not.toContain('class="cite"');
    expect(html).toContain('[7]');
    expect(html).toContain('<code>choices[1]</code>');
  });

  it('renders Markdown', () => {
    expect(renderAnswer('**base URL**', [])).toContain('<strong>base URL</strong>');
  });
});
