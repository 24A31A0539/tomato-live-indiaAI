import { ArrowRight, Package, RefreshCw, ShieldAlert } from 'lucide-react';
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { listMyOrders } from '../api/orders';
import { Button } from '../components/ui/Button';
import { useAuth } from '../context/AuthContext';
import { ApiClientError } from '../lib/apiClient';
import {
  formatDateTime,
  formatMoney,
  formatOrderStatus,
  formatPaymentStatus,
} from '../lib/format';

const PAGE_SIZE = 10;

export function OrdersPage() {
  const { user, isAuthenticated, isRestoring } = useAuth();
  const [page, setPage] = useState(0);

  const isCustomer = Boolean(isAuthenticated && user?.roles.includes('CUSTOMER'));

  const ordersQuery = useQuery({
    queryKey: ['my-orders', page],
    queryFn: ({ signal }) => listMyOrders(page, PAGE_SIZE, signal),
    enabled: isCustomer,
  });

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-4xl px-4 py-12 sm:px-6">
        <div className="h-44 animate-pulse rounded-3xl bg-cream-200/70" />
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <Package className="mx-auto h-10 w-10 text-tomato-500" />
        <h1 className="mt-4 font-display text-2xl font-bold text-ink-950">Sign in to view your orders</h1>
        <p className="mt-2 text-sm text-ink-500">
          See your past orders, payment status, and receipts in one place.
        </p>
        <Link to="/login" className="mt-6 inline-block">
          <Button>Log in</Button>
        </Link>
      </div>
    );
  }

  if (!isCustomer) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <ShieldAlert className="mx-auto h-10 w-10 text-saffron-500" />
        <h1 className="mt-4 font-display text-2xl font-bold text-ink-950">Customer account required</h1>
        <p className="mt-2 text-sm text-ink-500">
          Order history is available for customer accounts.
        </p>
        <Link to="/" className="mt-6 inline-block">
          <Button variant="outline">Back home</Button>
        </Link>
      </div>
    );
  }

  const data = ordersQuery.data;

  return (
    <div className="mx-auto max-w-4xl px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-display text-3xl font-extrabold tracking-tight text-ink-950">
            My orders
          </h1>
          <p className="mt-1 text-sm text-ink-500">
            {data
              ? `${data.totalElements} ${data.totalElements === 1 ? 'order' : 'orders'} placed`
              : 'Your Tomato Live order history'}
          </p>
        </div>

        <Button
          size="sm"
          variant="outline"
          isLoading={ordersQuery.isFetching}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={() => void ordersQuery.refetch()}
        >
          Refresh
        </Button>
      </div>

      {ordersQuery.isLoading && (
        <div className="mt-6 space-y-4">
          {Array.from({ length: 3 }).map((_, i) => (
            <div key={i} className="h-28 animate-pulse rounded-2xl bg-cream-200/70" />
          ))}
        </div>
      )}

      {ordersQuery.isError && !ordersQuery.isLoading && (
        <div className="mt-6 rounded-3xl border border-tomato-200 bg-white p-8 text-center">
          <p className="font-display text-lg font-bold text-ink-950">Could not load your orders</p>
          <p className="mt-1.5 text-sm text-ink-500">
            {ordersQuery.error instanceof ApiClientError
              ? ordersQuery.error.message
              : 'Please try again shortly.'}
          </p>
          <Button
            variant="outline"
            size="sm"
            className="mt-4"
            onClick={() => void ordersQuery.refetch()}
          >
            Try again
          </Button>
        </div>
      )}

      {!ordersQuery.isLoading && !ordersQuery.isError && data && data.content.length === 0 && (
        <div className="mt-8 rounded-3xl border border-dashed border-ink-200 bg-white px-6 py-14 text-center">
          <Package className="mx-auto h-10 w-10 text-ink-300" />
          <h2 className="mt-4 font-display text-xl font-bold text-ink-950">No orders yet</h2>
          <p className="mx-auto mt-2 max-w-sm text-sm text-ink-500">
            When you place an order, it will appear here with its live payment and delivery status.
          </p>
          <Link to="/#restaurants" className="mt-6 inline-block">
            <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Browse restaurants</Button>
          </Link>
        </div>
      )}

      {!ordersQuery.isLoading && !ordersQuery.isError && data && data.content.length > 0 && (
        <>
          <ul className="mt-6 space-y-4">
            {data.content.map((order) => (
              <li key={order.id}>
                <Link
                  to={`/orders/${order.id}`}
                  className="group block rounded-3xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)] transition hover:-translate-y-0.5 hover:border-tomato-200 hover:shadow-[var(--shadow-card)] sm:p-6"
                >
                  <div className="flex flex-wrap items-start justify-between gap-3">
                    <div>
                      <p className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                        {formatDateTime(order.createdAt)}
                      </p>
                      <h2 className="mt-1 font-display text-lg font-bold text-ink-950 group-hover:text-tomato-600">
                        {formatOrderStatus(order.status)}
                      </h2>
                      <p className="mt-1 line-clamp-1 text-xs text-ink-500">
                        {order.items.map((i) => `${i.quantity}× ${i.itemName}`).join(', ')}
                      </p>
                    </div>

                    <div className="text-right">
                      <p className="font-display text-lg font-extrabold text-ink-950">
                        {formatMoney(order.totalAmount, order.currency)}
                      </p>
                      <span
                        className={`mt-1 inline-flex rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                          order.paymentStatus === 'PAID'
                            ? 'bg-herb-50 text-herb-700'
                            : order.paymentStatus === 'FAILED'
                              ? 'bg-tomato-50 text-tomato-700'
                              : 'bg-saffron-50 text-amber-900'
                        }`}
                      >
                        {formatPaymentStatus(order.paymentStatus)}
                      </span>
                    </div>
                  </div>
                </Link>
              </li>
            ))}
          </ul>

          {data.totalPages > 1 && (
            <div className="mt-8 flex items-center justify-center gap-3">
              <Button
                variant="outline"
                size="sm"
                disabled={page <= 0}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </Button>
              <span className="text-sm font-medium text-ink-600">
                Page {data.page + 1} of {data.totalPages}
              </span>
              <Button
                variant="outline"
                size="sm"
                disabled={page + 1 >= data.totalPages}
                onClick={() => setPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          )}
        </>
      )}
    </div>
  );
}
