import { AbstractAgent, BaseEvent, EventType, RunAgentInput } from '@ag-ui/client';
import { Observable, from } from 'rxjs';
import { Source } from './chat.types';

export type Script = (input: RunAgentInput) => BaseEvent[];

/**
 * An AG-UI agent that replays scripted events, one script per run. It goes through
 * the real client, which checks the event order and applies the events.
 */
export class ScriptedAgent extends AbstractAgent {
  readonly inputs: RunAgentInput[] = [];

  constructor(private readonly scripts: Script[]) {
    super();
  }

  run(input: RunAgentInput): Observable<BaseEvent> {
    this.inputs.push(input);
    const script = this.scripts.shift();
    if (!script) throw new Error('no script left');
    return from(script(input));
  }
}

export const source = (n: number, cited = false): Source => ({
  n,
  title: 'Running AI locally with LM Studio',
  section: `Section ${n}`,
  url: `https://example.test/${n}/`,
  score: 0.7,
  cited,
});

/** The events our backend sends for one answer. */
export function answer(text: string[], sources: Source[], citedSources = sources): Script {
  return (input) => [
    { type: EventType.RUN_STARTED, threadId: input.threadId, runId: input.runId },
    { type: EventType.STEP_STARTED, stepName: 'search' },
    { type: EventType.STEP_FINISHED, stepName: 'search' },
    { type: EventType.STATE_SNAPSHOT, snapshot: { sources } },
    { type: EventType.TEXT_MESSAGE_START, messageId: 'm-' + input.runId, role: 'assistant' },
    ...text.map((delta) => ({ type: EventType.TEXT_MESSAGE_CONTENT, messageId: 'm-' + input.runId, delta })),
    { type: EventType.TEXT_MESSAGE_END, messageId: 'm-' + input.runId },
    { type: EventType.STATE_SNAPSHOT, snapshot: { sources: citedSources } },
    { type: EventType.RUN_FINISHED, threadId: input.threadId, runId: input.runId },
  ] as BaseEvent[];
}

export function failure(message: string): Script {
  return (input) =>
    [
      { type: EventType.RUN_STARTED, threadId: input.threadId, runId: input.runId },
      { type: EventType.RUN_ERROR, message },
    ] as BaseEvent[];
}
