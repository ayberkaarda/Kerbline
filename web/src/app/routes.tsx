import type { RouteObject } from 'react-router';
import { LivePage } from '../board/LivePage';
import { OrderPage } from '../orders/OrderPage';
import { Layout } from './Layout';
import { PageCrashed, PageNotFound } from './PageNotFound';

export const routes: RouteObject[] = [
  {
    element: <Layout />,
    errorElement: <PageCrashed />,
    children: [
      { path: '/', element: <LivePage /> },
      { path: '/orders/:id', element: <OrderPage /> },
      { path: '*', element: <PageNotFound /> },
    ],
  },
];
