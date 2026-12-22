import { Navigate, useLocation } from 'react-router-dom';

import Spinner from '../../../shared/components/feedback/Spinner';
import { useAuth } from '../hooks/useAuth';
import { resolvePostLoginRedirect } from '../utils/roleRedirect';

export default function GuestOnly({ children }) {
  const { isAuthenticated, isLoading, user } = useAuth();
  const location = useLocation();

  if (isLoading) {
    return (
      <div style={{ display: 'flex', justifyContent: 'center', padding: '64px' }}>
        <Spinner label="Loading..." />
      </div>
    );
  }

  if (isAuthenticated) {
    return <Navigate to={resolvePostLoginRedirect(user, location.state?.from)} replace />;
  }

  return children;
}
