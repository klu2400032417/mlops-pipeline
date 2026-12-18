import { useEffect, useState } from 'react';
import {
  Activity, Cpu, Database, Layers, LogOut, ShieldCheck,
} from 'lucide-react';
import api, { unwrapPage } from './api';
import { StatusBanner } from './components/UiState';
import AuthPage from './pages/AuthPage';
import DatasetsPage from './pages/DatasetsPage';
import PipelinesPage from './pages/PipelinesPage';
import ModelsPage from './pages/ModelsPage';
import InferencePage from './pages/InferencePage';
import AdminPage from './pages/AdminPage';

export default function App() {
  const [user, setUser] = useState(() => {
    try {
      const saved = localStorage.getItem('user');
      return saved ? JSON.parse(saved) : null;
    } catch {
      return null;
    }
  });
  const [activeTab, setActiveTab] = useState('datasets');
  const [health, setHealth] = useState('CHECKING');
  const [projects, setProjects] = useState([]);
  const [activeProjectId, setActiveProjectId] = useState(null);
  const [banner, setBanner] = useState(null);

  const notify = (type, text) => {
    setBanner({ type, text });
    window.clearTimeout(window.__mlopsBannerTimer);
    window.__mlopsBannerTimer = window.setTimeout(() => setBanner(null), 6000);
  };

  const handleLogout = () => {
    localStorage.removeItem('token');
    localStorage.removeItem('user');
    setUser(null);
    setProjects([]);
    setActiveProjectId(null);
  };

  const fetchShell = async () => {
    try {
      const [hRes, pRes] = await Promise.all([api.get('/health'), api.get('/projects?size=50')]);
      setHealth(hRes.data?.status || 'UP');
      const list = unwrapPage(pRes.data);
      setProjects(list);
      if (list.length > 0 && !activeProjectId) {
        setActiveProjectId(list[0].id);
      }
    } catch {
      setHealth('DOWN');
    }
  };

  useEffect(() => {
    const onExpired = () => {
      handleLogout();
      notify('warning', 'Session expired. Please sign in again.');
    };
    window.addEventListener('mlops-auth-expired', onExpired);
    return () => window.removeEventListener('mlops-auth-expired', onExpired);
  }, []);

  useEffect(() => {
    if (user) fetchShell();
  }, [user]);

  if (!user) {
    return (
      <AuthPage
        onAuthSuccess={(u) => {
          setUser(u);
          notify('success', `Welcome, ${u.username}!`);
        }}
      />
    );
  }

  const tabs = [
    { id: 'datasets', label: 'Projects & Datasets', icon: Database },
    { id: 'pipelines', label: 'Training & CI/CD', icon: Activity },
    { id: 'models', label: 'Model Registry', icon: Layers },
    { id: 'predict', label: 'Live Inference', icon: Cpu },
    ...(user.role === 'ROLE_ADMIN' ? [{ id: 'admin', label: 'Admin Console', icon: ShieldCheck }] : []),
  ];

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100">
      <header className="border-b border-slate-800 bg-slate-900/90 backdrop-blur sticky top-0 z-20">
        <div className="max-w-7xl mx-auto px-5 py-3.5 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <Cpu className="w-6 h-6 text-indigo-400" />
            <div>
              <span className="font-bold text-base text-white">MLOps Control Plane</span>
              <span className={`ml-2.5 text-[11px] px-2 py-0.5 rounded-full border ${
                health === 'UP'
                  ? 'bg-emerald-950 text-emerald-400 border-emerald-800'
                  : 'bg-red-950 text-red-400 border-red-800'
              }`}>
                API: {health}
              </span>
            </div>
          </div>

          <div className="flex items-center gap-3">
            <span className="text-xs text-slate-400">
              {user.username} <span className="text-indigo-400 font-semibold">({user.role})</span>
            </span>
            <button
              onClick={handleLogout}
              className="flex items-center gap-1.5 text-xs px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300"
            >
              <LogOut className="w-3.5 h-3.5" /> Logout
            </button>
          </div>
        </div>
      </header>

      <main className="max-w-7xl mx-auto px-5 py-6">
        <StatusBanner banner={banner} onDismiss={() => setBanner(null)} />

        {/* Navigation Tabs */}
        <nav className="flex overflow-x-auto gap-1 border-b border-slate-800 mb-6">
          {tabs.map((tab) => {
            const Icon = tab.icon;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={`flex items-center gap-2 px-4 py-2.5 text-xs font-semibold border-b-2 whitespace-nowrap transition ${
                  activeTab === tab.id
                    ? 'border-indigo-500 text-indigo-400'
                    : 'border-transparent text-slate-400 hover:text-slate-200'
                }`}
              >
                <Icon className="w-4 h-4" /> {tab.label}
              </button>
            );
          })}
        </nav>

        {activeTab === 'datasets' && (
          <DatasetsPage
            projects={projects}
            activeProjectId={activeProjectId}
            onSelectProject={setActiveProjectId}
            onProjectCreated={(p) => {
              setProjects([p, ...projects]);
              setActiveProjectId(p.id);
            }}
            notify={notify}
          />
        )}
        {activeTab === 'pipelines' && (
          <PipelinesPage
            user={user}
            activeProjectId={activeProjectId}
            onGoToDatasets={() => setActiveTab('datasets')}
            notify={notify}
          />
        )}
        {activeTab === 'models' && (
          <ModelsPage
            user={user}
            activeProjectId={activeProjectId}
            notify={notify}
          />
        )}
        {activeTab === 'predict' && (
          <InferencePage
            activeProjectId={activeProjectId}
            notify={notify}
          />
        )}
        {activeTab === 'admin' && user.role === 'ROLE_ADMIN' && (
          <AdminPage notify={notify} />
        )}
      </main>
    </div>
  );
}
