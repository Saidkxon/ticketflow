import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { App } from './App';
import { shouldRetry } from './api/retry';
import { SessionProvider } from './auth/SessionContext';
import '@fontsource-variable/inter/wght.css';
import './styles.css';

const queryClient = new QueryClient({ defaultOptions: { queries: { retry: shouldRetry } } });

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <SessionProvider>
          <App />
        </SessionProvider>
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
