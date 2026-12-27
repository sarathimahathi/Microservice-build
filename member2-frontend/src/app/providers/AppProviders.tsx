import type { ReactNode } from 'react';
import { ToastProvider } from '@/components/ui/ToastContext';
import { AuthProvider } from '@/features/auth/AuthContext';
import { GroupWorkspaceProvider } from '@/features/groups/GroupWorkspaceContext';
import { ThemeProvider } from '@/features/theme/ThemeContext';

interface AppProvidersProps {
  children: ReactNode;
}

export function AppProviders({ children }: AppProvidersProps) {
  return (
    <ThemeProvider>
      <ToastProvider>
        <AuthProvider>
          <GroupWorkspaceProvider>{children}</GroupWorkspaceProvider>
        </AuthProvider>
      </ToastProvider>
    </ThemeProvider>
  );
}
