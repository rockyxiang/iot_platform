import { Navigate, Route, Routes } from 'react-router-dom';
import MainLayout from '@/layouts/MainLayout';
import LoginPage from '@/pages/LoginPage';
import DashboardPage from '@/pages/DashboardPage';
import ProjectsPage from '@/pages/ProjectsPage';
import ProductsPage from '@/pages/ProductsPage';
import TslDesignerPage from '@/pages/TslDesignerPage';
import DevicesPage from '@/pages/DevicesPage';
import RulesPage from '@/pages/RulesPage';
import AuditLogsPage from '@/pages/AuditLogsPage';
import RbacPage from '@/pages/RbacPage';
import { useAuthStore } from '@/stores/authStore';

function RequireAuth({ children }: { children: JSX.Element }) {
  const token = useAuthStore((s) => s.token);
  if (!token) {
    return <Navigate to="/login" replace />;
  }
  return children;
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/"
        element={
          <RequireAuth>
            <MainLayout />
          </RequireAuth>
        }
      >
        <Route index element={<Navigate to="/dashboard" replace />} />
        <Route path="dashboard" element={<DashboardPage />} />
        <Route path="projects" element={<ProjectsPage />} />
        <Route path="products" element={<ProductsPage />} />
        <Route path="products/:productKey/tsl" element={<TslDesignerPage />} />
        <Route path="devices" element={<DevicesPage />} />
        <Route path="rules" element={<RulesPage />} />
        <Route path="logs" element={<AuditLogsPage />} />
        <Route path="rbac" element={<RbacPage />} />
      </Route>
    </Routes>
  );
}
