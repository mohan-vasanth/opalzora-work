# Opalzora Live View — customer frontend

React 19 + Vite 8 + TypeScript. The approved design lives in `src/styles/opalzora.css`, copied verbatim from `../opalzora-live-view-app.html`. New Phase 2 pieces (sign-in, empty/error states, filters, player states) are in `src/styles/additions.css` and reuse the same tokens.

## Run

```bash
npm install
npm run dev:demo     # labelled DEMO data, no backend needed (http://localhost:5173)
npm run dev          # real API: proxies /api to BACKEND_URL (default http://localhost:8080, Phase 3)
```

Demo accounts (demo mode only, password `Demo@1234`):

| Email | Shows |
|---|---|
| `demo@opalzora.test` | One project with photos, reports, inspections, a test-pattern camera and an offline camera |
| `multi@opalzora.test` | Two projects, so the project switcher appears; the second project shows the empty states |
| `new@opalzora.test` | Forced first-login password change; no project linked |

## Checks

```bash
npm run typecheck    # tsc -b
npm run lint         # eslint (bans dangerouslySetInnerHTML / innerHTML)
npm test             # Vitest + Testing Library
npm run test:e2e     # Playwright in the locally installed Google Chrome, 5 viewports (demo mode)
npm run test:integration  # real API mode against the Spring Boot backend's local harness (see ../backend/README.md)
npm run build        # production build → dist/
npm run build:demo   # demo build → dist-demo/
```

## Data sources

- `src/api/httpApi.ts`: the real backend client. httpOnly-cookie session, CSRF header, error envelope.
- `src/demo/demoApi.ts`: demo fixture. Only bundled in `--mode demo`. The production bundle is checked to contain none of its data or images.

## Live camera rules

- The **LIVE** badge appears only after the `<video>` element fires `playing` for a real (non-test) source, and disappears on errors or stalls.
- Test sources show **"Test video"** instead.
- Outside viewing hours, the player shows **"Outside Viewing Hours"** and doesn't request a stream.
- Viewing hours are enforced by the backend (Phase 3/6). The frontend only displays the backend's decision.
