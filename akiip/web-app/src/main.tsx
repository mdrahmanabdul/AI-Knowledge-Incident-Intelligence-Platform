import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { App } from './App';
import { login } from './auth';
import './styles.css';

const root = createRoot(document.getElementById('root')!);

// Nothing is shown before the user has signed in with Keycloak (Day 28).
login()
  .then(() => root.render(<StrictMode><BrowserRouter><App /></BrowserRouter></StrictMode>))
  .catch((e) => root.render(
    <div className="page">
      <h2>Cannot reach the sign-in server</h2>
      <p>Is Keycloak running on {import.meta.env.VITE_KEYCLOAK_URL ?? 'http://localhost:8180'}? Start it with
        <code> docker compose up -d keycloak</code> in deploy/docker-compose, then reload this page.</p>
      <pre>{String(e?.message ?? e ?? '')}</pre>
    </div>));
