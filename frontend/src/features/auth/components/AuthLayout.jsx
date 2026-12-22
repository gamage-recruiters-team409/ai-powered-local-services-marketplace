import { Link, Outlet } from 'react-router-dom';

import '../auth.css';

export default function AuthLayout() {
  return (
    <div className="auth-layout">
      <header className="auth-header">
        <Link to="/" className="auth-header__brand" aria-label="F Y X O home">
          <span className="auth-header__logo">
            <img src="/logo.png" alt="" className="auth-header__logo-image" />
          </span>
          <span className="auth-header__title">F Y X O</span>
        </Link>
        <Link to="/" className="auth-header__home-link">
          Back to Home
        </Link>
      </header>
      <main className="auth-content">
        <Outlet />
      </main>
    </div>
  );
}
