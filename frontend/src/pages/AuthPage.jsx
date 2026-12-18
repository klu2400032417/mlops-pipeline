import { useState } from 'react';
import { Cpu, Info, Loader2 } from 'lucide-react';
import api, { extractErrorMessage } from '../api';
import { StatusBanner } from '../components/UiState';

const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/;

export default function AuthPage({ onAuthSuccess }) {
  const [authMode, setAuthMode] = useState('login');
  const [username, setUsername] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [loading, setLoading] = useState(false);
  const [banner, setBanner] = useState(null);

  const handleSubmit = async (e) => {
    e.preventDefault();
    const cleanUser = username.trim();
    const cleanEmail = email.trim().toLowerCase();

    if (cleanUser.length < 3) {
      return setBanner({ type: 'error', text: 'Username must be at least 3 characters long.' });
    }
    if (authMode === 'register') {
      if (cleanUser.includes('@') && !EMAIL_RE.test(cleanUser)) {
        return setBanner({
          type: 'error',
          text: 'Invalid email format in username. Use a plain username (e.g. alice_ml) and enter your full email below.',
        });
      }
      if (!EMAIL_RE.test(cleanEmail)) {
        return setBanner({
          type: 'error',
          text: 'Please enter a valid email address (e.g. student@gmail.com or name@kluniversity.in).',
        });
      }
    } else if (cleanUser.includes('@') && !EMAIL_RE.test(cleanUser)) {
      return setBanner({
        type: 'error',
        text: 'Please enter a full valid email address (e.g. student@gmail.com) or your username.',
      });
    }

    if (password.length < 6) {
      return setBanner({ type: 'error', text: 'Password must be at least 6 characters long.' });
    }

    setLoading(true);
    setBanner(null);
    try {
      const endpoint = authMode === 'login' ? '/auth/login' : '/auth/register';
      const payload = authMode === 'register'
        ? { username: cleanUser, email: cleanEmail, password }
        : { username: cleanUser, password };
      const res = await api.post(endpoint, payload);
      localStorage.setItem('token', res.data.token);
      const userObj = {
        username: res.data.username,
        email: res.data.email,
        role: res.data.role,
      };
      localStorage.setItem('user', JSON.stringify(userObj));
      onAuthSuccess(userObj);
    } catch (err) {
      setBanner({ type: 'error', text: extractErrorMessage(err, 'Authentication failed') });
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen flex items-center justify-center p-4 bg-slate-950">
      <div className="w-full max-w-md bg-slate-900 border border-slate-800 rounded-2xl p-8 shadow-2xl">
        <div className="flex items-center gap-3 mb-6">
          <div className="p-2.5 rounded-xl bg-indigo-950 border border-indigo-800">
            <Cpu className="w-7 h-7 text-indigo-400" />
          </div>
          <div>
            <h1 className="text-xl font-bold text-white">MLOps Pipeline 066</h1>
            <p className="text-xs text-slate-400">Multi-User SaaS MLOps Control Plane</p>
          </div>
        </div>

        <StatusBanner banner={banner} onDismiss={() => setBanner(null)} />

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-xs font-medium text-slate-400 mb-1">
              {authMode === 'login' ? 'Username or Email' : 'Username'}
            </label>
            <input
              type="text"
              required
              autoComplete="username"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder={authMode === 'login' ? 'e.g. alice_ml or student@gmail.com' : 'e.g. alice_ml'}
              className="w-full px-3.5 py-2.5 bg-slate-950 border border-slate-700 rounded-lg text-sm text-white focus:outline-none focus:border-indigo-500"
            />
          </div>

          {authMode === 'register' && (
            <div>
              <label className="block text-xs font-medium text-slate-400 mb-1">
                Email Address (Gmail / University Email)
              </label>
              <input
                type="email"
                required
                autoComplete="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="e.g. student@gmail.com"
                className="w-full px-3.5 py-2.5 bg-slate-950 border border-slate-700 rounded-lg text-sm text-white focus:outline-none focus:border-indigo-500"
              />
            </div>
          )}

          <div>
            <label className="block text-xs font-medium text-slate-400 mb-1">Password</label>
            <input
              type="password"
              required
              autoComplete={authMode === 'login' ? 'current-password' : 'new-password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Minimum 6 characters"
              className="w-full px-3.5 py-2.5 bg-slate-950 border border-slate-700 rounded-lg text-sm text-white focus:outline-none focus:border-indigo-500"
            />
          </div>

          <div className="p-3 rounded-lg bg-slate-950 border border-slate-800 text-[11px] text-slate-400 flex items-start gap-2">
            <Info className="w-4 h-4 text-indigo-400 shrink-0 mt-0.5" />
            <div>
              <span className="text-slate-200 font-medium">How roles work:</span> You do not pick a role at login — it is assigned automatically for security. The first registered account becomes <span className="font-mono text-indigo-300">ROLE_ADMIN</span>; new accounts start as <span className="font-mono text-emerald-300">ROLE_USER</span> and can be promoted to <span className="font-mono text-amber-300">ROLE_REVIEWER</span> / <span className="font-mono text-indigo-300">ROLE_ADMIN</span> in Admin Console.
            </div>
          </div>

          <button
            type="submit"
            disabled={loading}
            className="w-full py-2.5 bg-indigo-600 hover:bg-indigo-500 disabled:opacity-60 text-white text-sm font-semibold rounded-lg transition flex items-center justify-center gap-2"
          >
            {loading && <Loader2 className="w-4 h-4 animate-spin" />}
            {authMode === 'login' ? 'Sign In' : 'Create Account'}
          </button>
        </form>

        <button
          type="button"
          onClick={() => {
            setAuthMode(authMode === 'login' ? 'register' : 'login');
            setBanner(null);
          }}
          className="w-full mt-5 text-xs text-slate-400 hover:text-indigo-400 text-center"
        >
          {authMode === 'login' ? 'Need an account? Create Account' : 'Already registered? Sign In'}
        </button>
      </div>
    </div>
  );
}
