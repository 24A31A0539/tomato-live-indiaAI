import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Bike,
  CheckCircle2,
  MapPin,
  Package,
  RefreshCw,
  Store,
} from 'lucide-react';
import { useState } from 'react';
import { listRiderOrders, updateRiderOrderStatus } from '../../api/rider';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import {
  formatDateTime,
  formatMoney,
  formatOrderStatus,
  formatPaymentStatus,
} from '../../lib/format';
import type { OrderStatus, RiderOrderResponse, RiderOrderTargetStatus } from '../../types/api';
import { Button } from '../ui/Button';
import { StatusBanner } from '../ui/StatusBanner';

const ACTIVE_POLL_MS = 10_000;
const HISTORY_PAGE_SIZE = 10;

const STATUS_BADGE: Record<OrderStatus, string> = {
  PLACED: 'border-saffron-100 bg-saffron-50 text-amber-900',
  ACCEPTED: 'border-tomato-200 bg-tomato-50 text-tomato-700',
  READY: 'border-herb-100 bg-herb-50 text-herb-700',
  PICKED_UP: 'border-sky-200 bg-sky-50 text-sky-800',
  DELIVERED: 'border-ink-200 bg-cream-100 text-ink-700',
};

function shortId(id: string): string {
  return id.length > 13 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

interface RiderDeliveriesSectionProps {
  riderId: string;
}

export function RiderDeliveriesSection({ riderId }: RiderDeliveriesSectionProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [view, setView] = useState<'ACTIVE' | 'HISTORY'>('ACTIVE');
  const [historyPage, setHistoryPage] = useState(0);
  const [actionError, setActionError] = useState<string | null>(null);
  const [pendingOrder, setPendingOrder] = useState<{
    orderId: string;
    target: RiderOrderTargetStatus;
  } | null>(null);

  // Separate queries keep active orders isolated from large delivered histories
  const readyOrdersQuery = useQuery({
    queryKey: ['rider', 'orders', riderId, 'READY'],
    queryFn: ({ signal }) => listRiderOrders(riderId, { status: 'READY', page: 0, size: 20 }, signal),
    enabled: Boolean(riderId),
    refetchInterval: ACTIVE_POLL_MS,
  });

  const pickedUpOrdersQuery = useQuery({
    queryKey: ['rider', 'orders', riderId, 'PICKED_UP'],
    queryFn: ({ signal }) =>
      listRiderOrders(riderId, { status: 'PICKED_UP', page: 0, size: 20 }, signal),
    enabled: Boolean(riderId),
    refetchInterval: ACTIVE_POLL_MS,
  });

  const historyQuery = useQuery({
    queryKey: ['rider', 'orders', riderId, 'DELIVERED', historyPage],
    queryFn: ({ signal }) =>
      listRiderOrders(
        riderId,
        { status: 'DELIVERED', page: historyPage, size: HISTORY_PAGE_SIZE },
        signal
      ),
    enabled: Boolean(riderId),
  });

  const transitionMutation = useMutation({
    mutationFn: ({ orderId, status }: { orderId: string; status: RiderOrderTargetStatus }) =>
      updateRiderOrderStatus(orderId, status),
    onMutate: ({ orderId, status }) => {
      setActionError(null);
      setPendingOrder({ orderId, target: status });
    },
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: ['rider', 'orders', riderId] });
      void queryClient.invalidateQueries({ queryKey: ['rider', 'profile', riderId] });
      void queryClient.invalidateQueries({ queryKey: ['rider', 'offers', riderId] });
      notify(
        'success',
        updated.status === 'PICKED_UP' ? 'Order picked up' : 'Order delivered',
        updated.status === 'PICKED_UP'
          ? `Order #${shortId(updated.id)} is now on the way.`
          : `Order #${shortId(updated.id)} completed. Capacity slot released.`
      );
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError
          ? err.message
          : 'Could not update delivery status. Please try again.';
      setActionError(msg);
      void queryClient.invalidateQueries({ queryKey: ['rider', 'orders', riderId] });
      notify('error', 'Status update failed', msg);
    },
    onSettled: () => {
      setPendingOrder(null);
    },
  });

  const activeOrders: RiderOrderResponse[] = [
    ...(pickedUpOrdersQuery.data?.content ?? []),
    ...(readyOrdersQuery.data?.content ?? []),
  ];
  const activeCount =
    (readyOrdersQuery.data?.totalElements ?? 0) + (pickedUpOrdersQuery.data?.totalElements ?? 0);
  const deliveredTotal = historyQuery.data?.totalElements ?? 0;
  const historyOrders = historyQuery.data?.content ?? [];
  const historyTotalPages = historyQuery.data?.totalPages ?? 0;

  const isLoadingActive = readyOrdersQuery.isLoading || pickedUpOrdersQuery.isLoading;
  const activeError = readyOrdersQuery.error || pickedUpOrdersQuery.error;

  const isUpdatingOrder = (orderId: string, target: RiderOrderTargetStatus) =>
    transitionMutation.isPending &&
    pendingOrder?.orderId === orderId &&
    pendingOrder?.target === target;

  return (
    <section className="overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)]">
      <div className="flex flex-col gap-3 border-b border-cream-200 px-5 py-4 sm:flex-row sm:items-center sm:justify-between sm:px-6">
        <div className="inline-flex rounded-2xl bg-cream-100 p-1">
          <button
            type="button"
            onClick={() => setView('ACTIVE')}
            className={`inline-flex cursor-pointer items-center gap-2 rounded-xl px-4 py-2 text-sm font-semibold transition ${
              view === 'ACTIVE'
                ? 'bg-white text-ink-950 shadow-sm'
                : 'text-ink-600 hover:text-ink-900'
            }`}
          >
            <Bike className="h-4 w-4" />
            <span>Active deliveries</span>
            <span className="rounded-full bg-tomato-500 px-2 py-0.5 text-[11px] font-bold tabular-nums text-white">
              {activeCount}
            </span>
          </button>

          <button
            type="button"
            onClick={() => setView('HISTORY')}
            className={`inline-flex cursor-pointer items-center gap-2 rounded-xl px-4 py-2 text-sm font-semibold transition ${
              view === 'HISTORY'
                ? 'bg-white text-ink-950 shadow-sm'
                : 'text-ink-600 hover:text-ink-900'
            }`}
          >
            <CheckCircle2 className="h-4 w-4" />
            <span>Completed</span>
            <span className="rounded-full bg-cream-200 px-2 py-0.5 text-[11px] font-bold tabular-nums text-ink-700">
              {deliveredTotal}
            </span>
          </button>
        </div>

        <Button
          size="sm"
          variant="outline"
          isLoading={
            readyOrdersQuery.isFetching ||
            pickedUpOrdersQuery.isFetching ||
            historyQuery.isFetching
          }
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={() => void queryClient.invalidateQueries({ queryKey: ['rider', 'orders', riderId] })}
        >
          Refresh deliveries
        </Button>
      </div>

      <div className="p-5 sm:p-6">
        {actionError && (
          <StatusBanner tone="error" title="Could not update delivery" className="mb-4">
            {actionError}
          </StatusBanner>
        )}

        {view === 'ACTIVE' && (
          <>
            {isLoadingActive && (
              <div className="space-y-3">
                {Array.from({ length: 2 }).map((_, i) => (
                  <div key={i} className="h-36 animate-pulse rounded-2xl bg-cream-100" />
                ))}
              </div>
            )}

            {activeError && !isLoadingActive && (
              <StatusBanner tone="error" title="Could not load active deliveries">
                {activeError instanceof ApiClientError
                  ? activeError.message
                  : 'Please check your connection and try again.'}
              </StatusBanner>
            )}

            {!isLoadingActive && !activeError && activeOrders.length === 0 && (
              <div className="rounded-2xl border border-dashed border-ink-200 bg-cream-50/60 px-6 py-12 text-center">
                <Package className="mx-auto h-8 w-8 text-ink-300" />
                <p className="mt-2 font-display text-base font-bold text-ink-950">
                  No active deliveries assigned
                </p>
                <p className="mt-1 text-xs text-ink-500">
                  Accept an incoming delivery offer above to start a pickup and drop-off.
                </p>
              </div>
            )}

            {!isLoadingActive && !activeError && activeOrders.length > 0 && (
              <div className="space-y-4">
                {activeOrders.map((order) => (
                  <article
                    key={order.id}
                    className="rounded-2xl border border-ink-200/90 bg-white p-5 shadow-xs"
                  >
                    <div className="flex flex-wrap items-start justify-between gap-3 border-b border-cream-200 pb-4">
                      <div>
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-sm font-bold text-ink-950">
                            Order #{shortId(order.id)}
                          </span>
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${STATUS_BADGE[order.status]}`}
                          >
                            {formatOrderStatus(order.status)}
                          </span>
                        </div>
                        <p className="mt-1 text-xs text-ink-500">
                          Updated {formatDateTime(order.updatedAt)} · Payment:{' '}
                          {formatPaymentStatus(order.paymentStatus)}
                        </p>
                      </div>

                      <div className="text-right">
                        <p className="text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                          Order value
                        </p>
                        <p className="font-display text-lg font-extrabold tabular-nums text-ink-950">
                          {formatMoney(order.totalAmount, order.currency)}
                        </p>
                      </div>
                    </div>

                    <div className="mt-4 grid gap-4 sm:grid-cols-2">
                      <div className="rounded-xl border border-cream-200 bg-cream-50/70 p-3.5">
                        <p className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                          <Store className="h-3.5 w-3.5 text-tomato-500" />
                          Pickup from
                        </p>
                        <p className="mt-1 font-display text-sm font-bold text-ink-950">
                          {order.restaurantName}
                        </p>
                        <p className="mt-0.5 text-xs text-ink-600">{order.restaurantAddress}</p>
                        {order.restaurantLatitude !== null &&
                          order.restaurantLongitude !== null && (
                            <p className="mt-1 font-mono text-[11px] text-ink-400">
                              {order.restaurantLatitude.toFixed(5)},{' '}
                              {order.restaurantLongitude.toFixed(5)}
                            </p>
                          )}
                      </div>

                      <div className="rounded-xl border border-cream-200 bg-cream-50/70 p-3.5">
                        <p className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                          <MapPin className="h-3.5 w-3.5 text-herb-600" />
                          Deliver to
                        </p>
                        <p className="mt-1 text-sm font-semibold text-ink-950">
                          {order.deliveryAddress}
                        </p>
                        {order.deliveryLatitude !== null &&
                          order.deliveryLongitude !== null && (
                            <p className="mt-1 font-mono text-[11px] text-ink-400">
                              {order.deliveryLatitude.toFixed(5)},{' '}
                              {order.deliveryLongitude.toFixed(5)}
                            </p>
                          )}
                      </div>
                    </div>

                    <div className="mt-4 rounded-xl border border-cream-200 px-3.5 py-2.5 text-xs text-ink-700">
                      <span className="font-semibold text-ink-900">Items: </span>
                      {order.items.map((item) => `${item.quantity}× ${item.itemName}`).join(', ')}
                    </div>

                    <div className="mt-4 flex flex-wrap items-center justify-end gap-2.5">
                      {order.status === 'READY' && (
                        <Button
                          size="sm"
                          isLoading={isUpdatingOrder(order.id, 'PICKED_UP')}
                          disabled={transitionMutation.isPending}
                          onClick={() =>
                            transitionMutation.mutate({ orderId: order.id, status: 'PICKED_UP' })
                          }
                        >
                          Mark picked up
                        </Button>
                      )}

                      {order.status === 'PICKED_UP' && (
                        <Button
                          size="sm"
                          variant="secondary"
                          isLoading={isUpdatingOrder(order.id, 'DELIVERED')}
                          disabled={transitionMutation.isPending}
                          onClick={() =>
                            transitionMutation.mutate({ orderId: order.id, status: 'DELIVERED' })
                          }
                        >
                          Mark delivered
                        </Button>
                      )}
                    </div>
                  </article>
                ))}
              </div>
            )}
          </>
        )}

        {view === 'HISTORY' && (
          <>
            {historyQuery.isLoading && (
              <div className="space-y-3">
                {Array.from({ length: 3 }).map((_, i) => (
                  <div key={i} className="h-20 animate-pulse rounded-2xl bg-cream-100" />
                ))}
              </div>
            )}

            {historyQuery.isError && !historyQuery.isLoading && (
              <StatusBanner tone="error" title="Could not load delivery history">
                {historyQuery.error instanceof ApiClientError
                  ? historyQuery.error.message
                  : 'Please check your connection and try again.'}
              </StatusBanner>
            )}

            {!historyQuery.isLoading && !historyQuery.isError && historyOrders.length === 0 && (
              <div className="rounded-2xl border border-dashed border-ink-200 bg-cream-50/60 px-6 py-12 text-center">
                <CheckCircle2 className="mx-auto h-8 w-8 text-ink-300" />
                <p className="mt-2 font-display text-base font-bold text-ink-950">
                  No completed deliveries yet
                </p>
                <p className="mt-1 text-xs text-ink-500">
                  Delivered orders will be listed here once completed.
                </p>
              </div>
            )}

            {!historyQuery.isLoading && !historyQuery.isError && historyOrders.length > 0 && (
              <>
                <div className="divide-y divide-cream-100 rounded-2xl border border-cream-200">
                  {historyOrders.map((order) => (
                    <div
                      key={order.id}
                      className="flex flex-col gap-2 p-4 sm:flex-row sm:items-center sm:justify-between"
                    >
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-xs font-bold text-ink-950">
                            #{shortId(order.id)}
                          </span>
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-[11px] font-semibold ${STATUS_BADGE[order.status]}`}
                          >
                            {formatOrderStatus(order.status)}
                          </span>
                        </div>
                        <p className="mt-1 truncate text-xs font-semibold text-ink-800">
                          {order.restaurantName} → {order.deliveryAddress}
                        </p>
                        <p className="mt-0.5 text-[11px] text-ink-500">
                          Delivered {formatDateTime(order.updatedAt)}
                        </p>
                      </div>
                      <p className="shrink-0 font-display text-sm font-extrabold tabular-nums text-ink-950">
                        {formatMoney(order.totalAmount, order.currency)}
                      </p>
                    </div>
                  ))}
                </div>

                {historyTotalPages > 1 && (
                  <div className="mt-4 flex items-center justify-between text-xs text-ink-600">
                    <span>
                      Page <strong>{historyPage + 1}</strong> of{' '}
                      <strong>{historyTotalPages}</strong>
                    </span>
                    <div className="flex items-center gap-2">
                      <Button
                        size="sm"
                        variant="outline"
                        disabled={historyPage === 0 || historyQuery.isFetching}
                        onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                      >
                        Previous
                      </Button>
                      <Button
                        size="sm"
                        variant="outline"
                        disabled={historyPage + 1 >= historyTotalPages || historyQuery.isFetching}
                        onClick={() => setHistoryPage((p) => p + 1)}
                      >
                        Next
                      </Button>
                    </div>
                  </div>
                )}
              </>
            )}
          </>
        )}
      </div>
    </section>
  );
}
