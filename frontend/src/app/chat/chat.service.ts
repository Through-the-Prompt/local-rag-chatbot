import { computed, inject, Injectable, InjectionToken, signal } from '@angular/core';
import { AbstractAgent, HttpAgent } from '@ag-ui/client';
import { Source, Turn } from './chat.types';

/** Creates the AG-UI agent for a new conversation. Tests replace it with a fake. */
export const AGENT_FACTORY = new InjectionToken<() => AbstractAgent>('AGENT_FACTORY', {
  providedIn: 'root',
  factory: () => () => new HttpAgent({ url: '/agent/rag' }),
});

/**
 * The conversation, as signals, driven by AG-UI events.
 *
 * One question is one AG-UI run. The agent object keeps the thread ID, which
 * the backend uses as the conversation ID, so a new agent is a new conversation.
 */
@Injectable({ providedIn: 'root' })
export class ChatService {
  private readonly createAgent = inject(AGENT_FACTORY);
  private agent = this.createAgent();
  private stopped = false;

  private readonly turnsSignal = signal<Turn[]>([]);
  readonly turns = this.turnsSignal.asReadonly();

  /** The turn being answered, if any. */
  readonly current = computed(() => {
    const last = this.turns().at(-1);
    return last && (last.state === 'searching' || last.state === 'answering') ? last : undefined;
  });
  readonly busy = computed(() => this.current() !== undefined);

  /** Asks a question in the current conversation. */
  async ask(question: string): Promise<void> {
    const text = question.trim();
    if (!text || this.busy()) {
      return;
    }
    const turn: Turn = { id: crypto.randomUUID(), question: text, answer: '', sources: [], state: 'searching' };
    this.turnsSignal.update((turns) => [...turns, turn]);
    this.agent.addMessage({ id: crypto.randomUUID(), role: 'user', content: text });
    await this.run(turn.id);
  }

  /** Runs the last question again, after an error. Its message is still in the agent. */
  async retry(): Promise<void> {
    const last = this.turns().at(-1);
    if (!last || last.state !== 'error') {
      return;
    }
    this.patch(last.id, (t) => ({ ...t, answer: '', sources: [], state: 'searching', error: undefined }));
    await this.run(last.id);
  }

  /** Stops the answer being written. The backend stops the model when the connection closes. */
  stop(): void {
    if (this.busy()) {
      this.stopped = true;
      this.agent.abortRun();
    }
  }

  /** Starts over with a new thread ID, so the backend starts a new conversation. */
  newConversation(): void {
    this.stop();
    this.agent = this.createAgent();
    this.turnsSignal.set([]);
  }

  private async run(turnId: string): Promise<void> {
    this.stopped = false;
    try {
      await this.agent.runAgent(
        {},
        {
          onStateSnapshotEvent: ({ event }) => {
            const sources = (event.snapshot as { sources?: Source[] } | undefined)?.sources ?? [];
            this.patch(turnId, (t) => ({ ...t, sources }));
          },
          onTextMessageStartEvent: () => this.patch(turnId, (t) => ({ ...t, state: 'answering' })),
          onTextMessageContentEvent: ({ event }) =>
            this.patch(turnId, (t) => ({ ...t, answer: t.answer + event.delta })),
          onRunErrorEvent: ({ event }) => {
            // Stopping aborts the request, and the client reports that as an error too.
            if (!this.stopped) {
              this.patch(turnId, (t) => ({ ...t, state: 'error', error: event.message }));
            }
          },
        },
      );
      this.patch(turnId, (t) =>
        this.stopped ? { ...t, state: 'stopped' } : t.state === 'error' ? t : { ...t, state: 'done' },
      );
    } catch (e) {
      this.patch(turnId, (t) =>
        this.stopped
          ? { ...t, state: 'stopped' }
          : t.state === 'error'
            ? t
            : { ...t, state: 'error', error: describe(e) },
      );
    }
  }

  private patch(turnId: string, change: (turn: Turn) => Turn): void {
    this.turnsSignal.update((turns) => turns.map((t) => (t.id === turnId ? change(t) : t)));
  }
}

function describe(e: unknown): string {
  const message = e instanceof Error ? e.message : String(e);
  // fetch failing outright: the backend isn't running, or the dev proxy can't reach it.
  if (/fetch|network|ECONNREFUSED|HTTP 50[0-9]/i.test(message)) {
    return "Can't reach the chatbot backend. Is it running on port 8080?";
  }
  return message;
}
