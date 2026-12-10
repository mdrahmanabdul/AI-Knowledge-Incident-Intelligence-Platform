import { NavLink, Navigate, Route, Routes } from 'react-router-dom';
import { currentUser, isAdmin, logout } from './auth';
import { AdminPage } from './pages/AdminPage';
import { ApprovalsPage } from './pages/ApprovalsPage';
import { AskPage } from './pages/AskPage';
import { DocumentsPage } from './pages/DocumentsPage';
import { IncidentDetailPage, IncidentsPage, TrendsPage } from './pages/IncidentsPage';

export function App() {
  const user = currentUser();
  return (
    <div className="app">
      <header className="topbar">
        <span className="brand">AKIIP</span>
        <nav>
          <NavLink to="/ask">Ask</NavLink>
          <NavLink to="/documents">Documents</NavLink>
          <NavLink to="/incidents">Incidents</NavLink>
          <NavLink to="/approvals">Approvals</NavLink>
          {isAdmin() && <NavLink to="/admin">Admin</NavLink>}
        </nav>
        <span className="user" title={user.groups.join(', ')}>
          {user.name} <span className="muted">({user.groups.join(', ') || 'no groups'})</span>
          <button className="link" onClick={logout}>Sign out</button>
        </span>
      </header>
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/ask" replace />} />
          <Route path="/ask" element={<AskPage />} />
          <Route path="/ask/:conversationId" element={<AskPage />} />
          <Route path="/documents" element={<DocumentsPage />} />
          <Route path="/incidents" element={<IncidentsPage />} />
          <Route path="/incidents/trends" element={<TrendsPage />} />
          <Route path="/incidents/:id" element={<IncidentDetailPage />} />
          <Route path="/approvals" element={<ApprovalsPage />} />
          <Route path="/admin" element={isAdmin() ? <AdminPage /> : <Navigate to="/ask" replace />} />
          <Route path="*" element={<Navigate to="/ask" replace />} />
        </Routes>
      </main>
    </div>
  );
}
