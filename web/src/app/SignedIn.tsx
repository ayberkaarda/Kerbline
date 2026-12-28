import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { answer, Refused } from '../api/client';
import type { Session } from '../auth/session';
import { createLive } from '../live/stream';
import { ConsoleContext } from './console';
import { routes } from './routes';

const createQueries = () =>
  new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 5_000,
        refetchOnWindowFocus: false,
        // A refusal does not change by asking again.
        retry: (failures, error) => !(error instanceof Refused) && failures < 2,
        retryDelay: 600,
      },
    },
  });

/** Everything that belongs to one key. It is gone when the key is, so nothing of it can be seen with the next one. */
export function SignedIn({ session, signOut }: { session: Session; signOut: () => void }) {
  const [queries] = useState(createQueries);
  const [router] = useState(() => createBrowserRouter(routes));
  const [live] = useState(() => createLive(session.listen, () => answer(session.api.GET('/v1/board'))));

  useEffect(() => {
    live.start();
    return () => {
      live.stop();
      router.dispose();
    };
  }, [router, live]);

  const value = useMemo(() => ({ ...session, signOut, live }), [session, signOut, live]);
  return (
    <ConsoleContext value={value}>
      <QueryClientProvider client={queries}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </ConsoleContext>
  );
}
