import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { AGENT_FACTORY, ChatService } from './chat.service';
import { ScriptedAgent, Script, answer, failure, source } from './testing';

function setUp(...conversations: Script[][]) {
  const agents: ScriptedAgent[] = [];
  TestBed.configureTestingModule({
    providers: [
      {
        provide: AGENT_FACTORY,
        useValue: () => {
          const agent = new ScriptedAgent(conversations[agents.length] ?? []);
          agents.push(agent);
          return agent;
        },
      },
    ],
  });
  return { chat: TestBed.inject(ChatService), agents };
}

describe('ChatService', () => {
  it('builds a turn from the events: sources, streamed text, cited sources', async () => {
    const { chat } = setUp([
      answer(['It listens on ', 'port 1234 [2].'], [source(1), source(2)], [source(1), source(2, true)]),
    ]);

    await chat.ask('Which port does LM Studio use?');

    const [turn] = chat.turns();
    expect(turn.state).toBe('done');
    expect(turn.answer).toBe('It listens on port 1234 [2].');
    expect(turn.sources.map((s) => s.cited)).toEqual([false, true]);
    expect(chat.busy()).toBe(false);
  });

  it('asks follow-ups in the same thread, which is the conversation on the server', async () => {
    const { chat, agents } = setUp([answer(['First.'], [source(1)]), answer(['Second.'], [source(1)])]);

    await chat.ask('How do I use Ollama from OpenAI code?');
    await chat.ask('And with LM Studio?');

    const [first, second] = agents[0].inputs;
    expect(second.threadId).toBe(first.threadId);
    expect(second.messages.at(-1)).toMatchObject({ role: 'user', content: 'And with LM Studio?' });
    expect(chat.turns().map((t) => t.answer)).toEqual(['First.', 'Second.']);
  });

  it('shows a run error, and retries the same question without asking it twice', async () => {
    const { chat, agents } = setUp([
      failure("Can't reach Ollama. Is it running? Start the app, or run: ollama serve"),
      answer(['Now it works.'], [source(1)]),
    ]);

    await chat.ask('What is LM Studio?');
    expect(chat.turns()[0]).toMatchObject({ state: 'error', error: expect.stringContaining("Can't reach Ollama") });

    await chat.retry();

    expect(chat.turns()).toHaveLength(1);
    expect(chat.turns()[0]).toMatchObject({ state: 'done', answer: 'Now it works.', error: undefined });
    const userMessages = agents[0].inputs[1].messages.filter((m) => m.role === 'user');
    expect(userMessages).toHaveLength(1);
  });

  it('starts a new thread for a new conversation', async () => {
    const { chat, agents } = setUp([answer(['One.'], [])], [answer(['Two.'], [])]);

    await chat.ask('First question');
    chat.newConversation();
    await chat.ask('Another question');

    expect(agents).toHaveLength(2);
    expect(agents[1].inputs[0].threadId).not.toBe(agents[0].inputs[0].threadId);
    expect(chat.turns().map((t) => t.question)).toEqual(['Another question']);
  });
});
