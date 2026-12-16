# Frontend

The chat interface: Angular 22 (standalone, zoneless, signals) on the backend's AG-UI endpoint, with the official `@ag-ui/client`.

```bash
npm install
npm start          # http://localhost:4200, with the backend running on port 8080
npm test           # unit tests (Vitest)
npm run build      # production build in dist/
```

`npm start` proxies `/agent` and `/api` to `http://localhost:8080` (see `proxy.conf.json`), so the browser talks to one origin and the backend needs no CORS settings.

- `src/app/chat/chat.service.ts`: the conversation as signals, driven by AG-UI events.
- `src/app/chat/answer-markdown.ts`: renders an answer's Markdown, with `[n]` linked to its source.
- `src/app/app.ts` and `app.html`: the page.
