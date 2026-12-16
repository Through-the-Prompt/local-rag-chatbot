// Asks each argument as a question, in one conversation, and prints the AG-UI events.
//   npm install
//   npm run chat -- "How do I use Ollama from code written for OpenAI?" "And how do I do that with LM Studio?"
import { HttpAgent } from "@ag-ui/client";

const url = process.env.AGENT_URL ?? "http://localhost:8080/agent/rag";
const questions = process.argv.slice(2);
if (questions.length === 0) {
  console.error('Usage: npm run chat -- "first question" ["follow-up" ...]');
  process.exit(1);
}

// The thread ID is the conversation: the client makes one up, the server remembers it.
const agent = new HttpAgent({ url });
console.log(`thread ${agent.threadId}\n`);

for (const question of questions) {
  console.log(`> ${question}`);
  agent.addMessage({ id: crypto.randomUUID(), role: "user", content: question });
  const start = performance.now();
  const ms = () => `${Math.round(performance.now() - start)} ms`.padStart(8);

  await agent.runAgent({}, {
    onStepStartedEvent: ({ event }) => console.log(`${ms()}  step started: ${event.stepName}`),
    onStepFinishedEvent: ({ event }) => console.log(`${ms()}  step finished: ${event.stepName}`),
    onStateSnapshotEvent: ({ event }) => {
      for (const s of event.snapshot.sources ?? []) {
        console.log(`${ms()}  [${s.n}]${s.cited ? "*" : " "} ${s.title} › ${s.section} (${s.score})`);
      }
    },
    onTextMessageStartEvent: () => process.stdout.write(`${ms()}  `),
    onTextMessageContentEvent: ({ event }) => process.stdout.write(event.delta),
    onTextMessageEndEvent: () => process.stdout.write("\n"),
    onRunErrorEvent: ({ event }) => console.log(`${ms()}  error: ${event.message}`),
  });
  console.log(`${ms()}  done\n`);
}
