import { useQueries, useQuery, type UseQueryResult } from '@tanstack/react-query';
import { useConsole } from '../app/console';
import { routeKey } from '../live/derive';
import { answer, type Courier, type Path } from './client';

/**
 * The ways of couriers along the streets. A way is asked for again when the stops change, and not when the courier has
 * moved: what is behind them is left out when it is drawn.
 */
export function usePaths(couriers: Courier[]): Map<string, Path> {
  const { api } = useConsole();
  return useQueries({
    queries: couriers.map((courier) => ({
      queryKey: ['path', courier.id, routeKey(courier)],
      queryFn: () => answer(api.GET('/v1/couriers/{id}/path', { params: { path: { id: courier.id } } })),
      staleTime: Infinity,
      gcTime: 60_000,
    })),
    combine: byCourier,
  });
}

function byCourier(results: UseQueryResult<Path>[]): Map<string, Path> {
  return new Map(results.flatMap(({ data }) => (data ? [[data.courierId, data] as const] : [])));
}

/** The way of one courier, with the rides as they are now. */
export function usePath(courier: Courier | undefined) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['path', courier?.id, courier && routeKey(courier)],
    queryFn: () =>
      answer(api.GET('/v1/couriers/{id}/path', { params: { path: { id: (courier as Courier).id } } })),
    enabled: courier !== undefined && courier.position !== null && courier.stops.length > 0,
    // The first ride gets shorter while the courier is on the way.
    refetchInterval: 15_000,
    gcTime: 60_000,
  });
}

const one = (id: number) => ({ params: { path: { id } } });

/** An order that may be over already. `news` changes whenever something happens to it. */
export function useOrder(id: number, news: string) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['order', id, 'view', news],
    queryFn: () => answer(api.GET('/v1/orders/{id}', one(id))),
    placeholderData: (before) => (before?.id === id ? before : undefined),
  });
}

export function useHistory(id: number, news: string) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['order', id, 'history', news],
    queryFn: () => answer(api.GET('/v1/orders/{id}/history', one(id))),
    placeholderData: (before) => (before?.orderId === id ? before : undefined),
  });
}

/** What everybody on duty would cost now. It is as old as the last question, so it is asked again now and then. */
export function useCandidates(id: number, news: string, enabled: boolean) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['order', id, 'candidates', news],
    queryFn: () => answer(api.GET('/v1/orders/{id}/candidates', one(id))),
    enabled,
    refetchInterval: 15_000,
    placeholderData: (before) => (before?.orderId === id ? before : undefined),
  });
}
