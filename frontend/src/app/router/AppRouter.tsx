import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '@/components/layout/AppLayout';
import { AdminPage } from '@/features/admin/AdminPage';
import { ReportDetailPage } from '@/features/admin/ReportDetailPage';
import { SubmitReportPage } from '@/features/admin/SubmitReportPage';
import { LoginPage } from '@/features/auth/LoginPage';
import { ProtectedRoute } from '@/features/auth/ProtectedRoute';
import { DashboardPage } from '@/features/dashboard/DashboardPage';
import { ExpenseDetailPage } from '@/features/expenses/ExpenseDetailPage';
import { ExpensesPage } from '@/features/expenses/ExpensesPage';
import { GroupsPage } from '@/features/groups/GroupsPage';
import { AlbumDetailPage } from '@/features/media/AlbumDetailPage';
import { MediaDetailPage } from '@/features/media/MediaDetailPage';
import { MediaPage } from '@/features/media/MediaPage';
import { SettlementsPage } from '@/features/settlements/SettlementsPage';

export function AppRouter() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route element={<ProtectedRoute />}>
          <Route element={<AppLayout />}>
            <Route index element={<Navigate to="/dashboard" replace />} />
            <Route path="/dashboard" element={<DashboardPage />} />
            <Route path="/groups" element={<GroupsPage />} />
            <Route path="/expenses" element={<ExpensesPage />} />
            <Route path="/expenses/:expenseId" element={<ExpenseDetailPage />} />
            <Route path="/settlements" element={<SettlementsPage />} />
            <Route path="/media" element={<MediaPage />} />
            <Route path="/media/:mediaId" element={<MediaDetailPage />} />
            <Route path="/albums/:albumId" element={<AlbumDetailPage />} />
            <Route path="/report" element={<SubmitReportPage />} />
            <Route path="/admin" element={<AdminPage />} />
            <Route path="/admin/reports/:reportId" element={<ReportDetailPage />} />
          </Route>
        </Route>
        <Route path="*" element={<Navigate to="/dashboard" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
