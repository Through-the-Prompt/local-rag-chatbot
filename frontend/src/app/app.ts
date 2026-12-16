import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, signal, viewChild } from '@angular/core';
import { ChatService } from './chat/chat.service';
import { renderAnswer } from './chat/answer-markdown';
import { Source, Turn } from './chat/chat.types';

@Component({
  selector: 'app-root',
  templateUrl: './app.html',
  styleUrl: './app.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly chat = inject(ChatService);
  protected readonly draft = signal('');
  private readonly input = viewChild.required<ElementRef<HTMLTextAreaElement>>('input');

  protected readonly suggestions = [
    'How do I use Ollama from code written for OpenAI?',
    'Can I run LM Studio on an Intel Mac?',
    'What makes something an AI agent?',
  ];

  /** What a screen reader hears: progress, then the finished answer. Never every token. */
  protected readonly announcement = computed(() => {
    const last = this.chat.turns().at(-1);
    if (!last) return '';
    switch (last.state) {
      case 'searching':
        return last.sources.length > 0
          ? `Found ${last.sources.length} sources. Reading them.`
          : 'Searching the documents.';
      case 'answering':
        return 'Writing the answer.';
      case 'done':
        // The text as it's shown, not the Markdown: no asterisks or backticks read out.
        return `Answer: ${plainText(renderAnswer(last.answer, last.sources))}`;
      case 'stopped':
        return 'Stopped.';
      case 'error':
        return `Error: ${last.error}`;
    }
  });

  constructor() {
    // Keep the newest text in view while it streams, unless the reader scrolled up.
    effect(() => {
      this.chat.turns();
      const nearBottom = window.innerHeight + window.scrollY >= document.body.scrollHeight - 160;
      if (nearBottom) {
        requestAnimationFrame(() => window.scrollTo({ top: document.body.scrollHeight }));
      }
    });
  }

  protected send(text = this.draft()): void {
    if (!text.trim() || this.chat.busy()) return;
    this.draft.set('');
    // Clear the box itself too: if Enter comes before Angular has rendered the typed
    // text, the bound value goes from '' to '' and Angular sees nothing to update.
    const box = this.input().nativeElement;
    box.value = '';
    void this.chat.ask(text);
    box.focus();
  }

  protected onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      this.send();
    } else if (event.key === 'Escape') {
      this.chat.stop();
    }
  }

  protected newConversation(): void {
    this.chat.newConversation();
    this.input().nativeElement.focus();
  }

  protected html(turn: Turn): string {
    return renderAnswer(turn.answer, turn.sources);
  }

  /** After the answer: the cited sources first, the rest under "Also searched". */
  protected cited(turn: Turn): Source[] {
    return turn.state === 'done' ? turn.sources.filter((s) => s.cited) : [];
  }

  protected others(turn: Turn): Source[] {
    const cited = this.cited(turn);
    return turn.sources.filter((s) => !cited.includes(s));
  }
}

function plainText(html: string): string {
  return new DOMParser().parseFromString(html, 'text/html').body.textContent?.trim() ?? '';
}
