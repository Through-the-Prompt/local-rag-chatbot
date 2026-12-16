import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { App } from './app';
import { AGENT_FACTORY } from './chat/chat.service';
import { ScriptedAgent, answer, source } from './chat/testing';

describe('App', () => {
  async function render(...text: string[]) {
    TestBed.configureTestingModule({
      imports: [App],
      providers: [{ provide: AGENT_FACTORY, useValue: () => new ScriptedAgent([answer(text, [source(1, true)])]) }],
    });
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    (element.querySelector('.suggestion') as HTMLButtonElement).click();
    await fixture.whenStable();
    await new Promise((r) => setTimeout(r));
    await fixture.whenStable();
    return element;
  }

  it('shows the answer with its cited source', async () => {
    const element = await render('Change the **base URL** [1].');
    expect(element.querySelector('.answer strong')?.textContent).toBe('base URL');
    expect(element.querySelector('.answer a.cite')?.getAttribute('href')).toBe('https://example.test/1/');
    expect(element.querySelector('.sources h3')?.textContent).toBe('Sources');
  });

  it("removes HTML from the model's answer that could run code", async () => {
    const element = await render('Look: <img src="x" onerror="alert(1)"> <script>alert(2)</script>');
    const answerHtml = element.querySelector('.answer')!.innerHTML;
    expect(answerHtml).not.toContain('onerror');
    expect(answerHtml).not.toContain('<script');
  });
});

describe('App composer', () => {
  it('empties the question box on Enter, even before Angular rendered the typed text', async () => {
    TestBed.configureTestingModule({
      imports: [App],
      providers: [{ provide: AGENT_FACTORY, useValue: () => new ScriptedAgent([answer(['Hi.'], [])]) }],
    });
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const box = (fixture.nativeElement as HTMLElement).querySelector('textarea')!;
    box.value = 'What is LM Studio?';
    box.dispatchEvent(new Event('input'));
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    await fixture.whenStable();
    expect(box.value).toBe('');
  });
});
