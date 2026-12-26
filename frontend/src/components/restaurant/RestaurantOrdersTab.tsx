import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Bike,
  CheckCircle2,
  ChefHat,
  Clock,
  Eye,
  MapPin,
  PackageCheck,
  RefreshCw,
  ShoppingBag,
  X,
} from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import {
  getRestaurantOrder,
  listRestaurantOrders,
  updateRestaurantOrderStatus,
} from '../../api/restaurantOwner';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import {
  formatDateTime,
  formatMoney,
  formatOrderStatus,
  formatPaymentStatus,
} from '../../lib/format';
import type {
  DispatchStatus,
  OrderResponse,
  OrderStatus,
  PaymentStatus,
  RestaurantOrderTargetStatus,
} from '../../types/api';
import { Button } from '../ui/Button';
import { StatusBanner } from '../ui/StatusBanner';

const PAGE_SIZE = 15;

const ORDER_STATUS_BADGE: Record<OrderStatus, string> = {
  PLACED: 'border-saffron-100 bg-saffron-50 text-amber-900',
  ACCEPTED: 'border-tomato-200 bg-tomato-50 text-tomato-700',
  READY: 'border-herb-100 bg-herb-50 text-herb-700',
  PICKED_UP: 'border-sky-200 bg-sky-50 text-sky-800',
  DELIVERED: 'border-ink-200 bg-cream-100 text-ink-700',
};

const PAYMENT_STATUS_BADGE: Record<PaymentStatus, string> = {
  PAID: 'border-herb-100 bg-herb-50 text-herb-700',
  PENDING: 'border-saffron-100 bg-saffron-50 text-amber-900',
  FAILED: 'border-rose-200 bg-rose-50 text-rose-700',
};

function formatDispatchLabel(status: DispatchStatus): string {
  switch (status) {
    case 'IDLE':
      return 'Not started';
    case 'SEARCHING':
      return 'Finding delivery partner';
    case 'OFFERED':
      return 'Sending offers';
    case 'ASSIGNED':
      return 'Partner assigned';
    case 'FAILED':
      return 'Partner search paused';
  }
}

function shortId(id: string): string {
  return id.length > 13 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

function summarizeItems(order: OrderResponse): string {
  const totalQty = order.items.reduce((sum, item) => sum + item.quantity, 0);
  if (order.items.length === 0) return 'No items';
  const preview = order.items
    .slice(0, 2)
    .map((item) => `${item.quantity}× ${item.itemName}`)
    .join(', ');
  const remaining = order.items.length - 2;
  const suffix = remaining > 0 ? ` +${remaining} more` : '';
  return `${totalQty} ${totalQty === 1 ? 'item' : 'items'} · ${preview}${suffix}`;
}

function describeStatusError(err: unknown): string {
  if (err instanceof ApiClientError) {
    if (err.code === 'ORDER_NOT_PAID') {
      return 'Payment has not been confirmed for this order yet. It can only be accepted once paid.';
    }
    if (err.code === 'INVALID_ORDER_STATUS_TRANSITION') {
      return 'This order has already moved to another stage. The list has been refreshed with the latest status.';
    }
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again to continue.';
    }
    if (err.status === 403) {
      return 'You do not have permission to update this order.';
    }
    return err.message;
  }
  return 'Could not update the order status. Please try again.';
}

interface RestaurantOrdersTabProps {
  isEnabled: boolean;
  refetchInterval: number | false;
  refreshTick: number;
  onSyncTrigger: () => void;
}

export function RestaurantOrdersTab({
  isEnabled,
  refetchInterval,
  refreshTick,
  onSyncTrigger,
}: RestaurantOrdersTabProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [statusFilter, setStatusFilter] = useState<OrderStatus | 'ALL'>('ALL');
  const [paymentFilter, setPaymentFilter] = useState<PaymentStatus | 'ALL'>('ALL');
  const [page, setPage] = useState(0);
  const [selectedOrderId, setSelectedOrderId] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [pendingTransition, setPendingTransition] = useState<{
    orderId: string;
    target: RestaurantOrderTargetStatus;
  } | null>(null);

  // Triggered when parent clicks manual Refresh
  useEffect(() => {
    if (refreshTick > 0) {
      void queryClient.invalidateQueries({ queryKey: ['restaurant', 'orders'] });
      void queryClient.invalidateQueries({ queryKey: ['restaurant', 'order-counts'] });
    }
  }, [refreshTick, queryClient]);

  // Close modal on Escape
  useEffect(() => {
    if (!selectedOrderId) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setSelectedOrderId(null);
        setActionError(null);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [selectedOrderId]);

  // Real backend counts using size=1 totalElements (no invented metrics)
  const placedCount = useQuery({
    queryKey: ['restaurant', 'order-counts', 'PLACED'],
    queryFn: ({ signal }) => listRestaurantOrders({ status: 'PLACED', page: 0, size: 1 }, signal),
    enabled: isEnabled,
    refetchInterval,
  });
  const acceptedCount = useQuery({
    queryKey: ['restaurant', 'order-counts', 'ACCEPTED'],
    queryFn: ({ signal }) =>
      listRestaurantOrders({ status: 'ACCEPTED', page: 0, size: 1 }, signal),
    enabled: isEnabled,
    refetchInterval,
  });
  const readyCount = useQuery({
    queryKey: ['restaurant', 'order-counts', 'READY'],
    queryFn: ({ signal }) => listRestaurantOrders({ status: 'READY', page: 0, size: 1 }, signal),
    enabled: isEnabled,
    refetchInterval,
  });
  const deliveredCount = useQuery({
    queryKey: ['restaurant', 'order-counts', 'DELIVERED'],
    queryFn: ({ signal }) =>
      listRestaurantOrders({ status: 'DELIVERED', page: 0, size: 1 }, signal),
    enabled: isEnabled,
    refetchInterval,
  });

  const ordersQuery = useQuery({
    queryKey: ['restaurant', 'orders', statusFilter, paymentFilter, page],
    queryFn: ({ signal }) =>
      listRestaurantOrders(
        {
          status: statusFilter === 'ALL' ? undefined : statusFilter,
          paymentStatus: paymentFilter === 'ALL' ? undefined : paymentFilter,
          page,
          size: PAGE_SIZE,
        },
        signal
      ),
    enabled: isEnabled,
    refetchInterval,
  });

  const detailQuery = useQuery({
    queryKey: ['restaurant', 'order-detail', selectedOrderId],
    queryFn: ({ signal }) => getRestaurantOrder(selectedOrderId!, signal),
    enabled: isEnabled && Boolean(selectedOrderId),
    refetchInterval: selectedOrderId && refetchInterval ? refetchInterval : false,
  });

  const invalidateOrderQueries = () => {
    void queryClient.invalidateQueries({ queryKey: ['restaurant', 'orders'] });
    void queryClient.invalidateQueries({ queryKey: ['restaurant', 'order-counts'] });
    if (selectedOrderId) {
      void queryClient.invalidateQueries({
        queryKey: ['restaurant', 'order-detail', selectedOrderId],
      });
    }
    onSyncTrigger();
  };

  const transitionMutation = useMutation({
    mutationFn: ({ orderId, status }: { orderId: string; status: RestaurantOrderTargetStatus }) =>
      updateRestaurantOrderStatus(orderId, status),
    onMutate: ({ orderId, status }) => {
      setActionError(null);
      setPendingTransition({ orderId, target: status });
    },
    onSuccess: (updated) => {
      queryClient.setQueryData(['restaurant', 'order-detail', updated.id], updated);
      invalidateOrderQueries();
      notify(
        'success',
        updated.status === 'ACCEPTED' ? 'Order accepted' : 'Order marked ready',
        updated.status === 'ACCEPTED'
          ? `Order ${shortId(updated.id)} is now in preparation.`
          : `Order ${shortId(updated.id)} is ready for pickup. Nearby delivery partners will be notified.`
      );
    },
    onError: (err) => {
      const msg = describeStatusError(err);
      setActionError(msg);
      if (err instanceof ApiClientError && err.status === 409) {
        invalidateOrderQueries();
      }
      notify('error', 'Order update failed', msg);
    },
    onSettled: () => {
      setPendingTransition(null);
    },
  });

  const lastUpdatedLabel = useMemo(() => {
    const ts = ordersQuery.dataUpdatedAt;
    if (!ts) return 'Waiting for first sync';
    return new Intl.DateTimeFormat('en-IN', {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    }).format(new Date(ts));
  }, [ordersQuery.dataUpdatedAt]);

  const kpiCards = [
    {
      label: 'New orders',
      value: placedCount.isLoading ? '—' : String(placedCount.data?.totalElements ?? 0),
      icon: ShoppingBag,
      tone: 'bg-saffron-50 text-amber-700',
      status: 'PLACED' as const,
    },
    {
      label: 'Preparing',
      value: acceptedCount.isLoading ? '—' : String(acceptedCount.data?.totalElements ?? 0),
      icon: ChefHat,
      tone: 'bg-tomato-50 text-tomato-600',
      status: 'ACCEPTED' as const,
    },
    {
      label: 'Ready for pickup',
      value: readyCount.isLoading ? '—' : String(readyCount.data?.totalElements ?? 0),
      icon: PackageCheck,
      tone: 'bg-herb-50 text-herb-700',
      status: 'READY' as const,
    },
    {
      label: 'Delivered',
      value: deliveredCount.isLoading ? '—' : String(deliveredCount.data?.totalElements ?? 0),
      icon: CheckCircle2,
      tone: 'bg-cream-100 text-ink-700',
      status: 'DELIVERED' as const,
    },
  ];

  const ordersPage = ordersQuery.data;
  const orders = ordersPage?.content ?? [];
  const totalPages = ordersPage?.totalPages ?? 0;

  const isRowUpdating = (orderId: string, target: RestaurantOrderTargetStatus) =>
    transitionMutation.isPending &&
    pendingTransition?.orderId === orderId &&
    pendingTransition?.target === target;

  const handleTransition = (orderId: string, status: RestaurantOrderTargetStatus) => {
    if (transitionMutation.isPending) return;
    transitionMutation.mutate({ orderId, status });
  };

  return (
    <div className="space-y-6">
      {/* KPI cards driven solely by real backend order counts */}
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {kpiCards.map((card) => {
          const Icon = card.icon;
          const active = statusFilter === card.status;
          return (
            <button
              key={card.label}
              type="button"
              onClick={() => {
                setStatusFilter(active ? 'ALL' : card.status);
                setPage(0);
              }}
              className={`cursor-pointer rounded-2xl border bg-white p-5 text-left shadow-[var(--shadow-soft)] transition hover:-translate-y-0.5 hover:shadow-[var(--shadow-card)] ${
                active ? 'border-tomato-400 ring-2 ring-tomato-100' : 'border-ink-200/80'
              }`}
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                  {card.label}
                </span>
                <span className={`flex h-9 w-9 items-center justify-center rounded-xl ${card.tone}`}>
                  <Icon className="h-4 w-4" />
                </span>
              </div>
              <p className="mt-3 font-display text-3xl font-extrabold tabular-nums text-ink-950">
                {card.value}
              </p>
            </button>
          );
        })}
      </div>

      {/* Orders panel */}
      <div className="overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)]">
        {/* Filter bar */}
        <div className="flex flex-col gap-3 border-b border-cream-200 px-5 py-4 sm:px-6 lg:flex-row lg:items-center lg:justify-between">
          <div className="flex flex-wrap items-center gap-2">
            {(
              [
                { value: 'ALL', label: 'All orders' },
                { value: 'PLACED', label: 'Placed' },
                { value: 'ACCEPTED', label: 'Accepted' },
                { value: 'READY', label: 'Ready' },
                { value: 'PICKED_UP', label: 'Picked up' },
                { value: 'DELIVERED', label: 'Delivered' },
              ] as const
            ).map((opt) => {
              const active = statusFilter === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  onClick={() => {
                    setStatusFilter(opt.value);
                    setPage(0);
                  }}
                  className={`cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition ${
                    active
                      ? 'border-ink-950 bg-ink-950 text-white'
                      : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
                  }`}
                >
                  {opt.label}
                </button>
              );
            })}
          </div>

          <div className="flex items-center gap-2.5">
            <label htmlFor="payment-filter" className="text-xs font-semibold text-ink-500">
              Payment
            </label>
            <select
              id="payment-filter"
              value={paymentFilter}
              onChange={(e) => {
                setPaymentFilter(e.target.value as PaymentStatus | 'ALL');
                setPage(0);
              }}
              className="h-9 cursor-pointer rounded-xl border border-ink-200 bg-white px-3 text-xs font-semibold text-ink-800 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
            >
              <option value="ALL">All statuses</option>
              <option value="PAID">Paid</option>
              <option value="PENDING">Awaiting confirmation</option>
              <option value="FAILED">Failed</option>
            </select>
          </div>
        </div>

        {/* Sync info strip */}
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-cream-100 bg-cream-50/70 px-5 py-2.5 text-xs text-ink-500 sm:px-6">
          <span className="inline-flex items-center gap-1.5">
            <Clock className="h-3.5 w-3.5" />
            Last updated: {lastUpdatedLabel}
          </span>
          <span>
            {ordersPage ? `${ordersPage.totalElements} matching orders` : 'Live order queue'}
          </span>
        </div>

        {actionError && !selectedOrderId && (
          <div className="px-5 pt-4 sm:px-6">
            <StatusBanner tone="error" title="Could not update order">
              {actionError}
            </StatusBanner>
          </div>
        )}

        {/* Loading */}
        {ordersQuery.isLoading && (
          <div className="space-y-3 p-6">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="h-20 animate-pulse rounded-2xl bg-cream-100" />
            ))}
          </div>
        )}

        {/* Error */}
        {ordersQuery.isError && !ordersQuery.isLoading && (
          <div className="p-10 text-center">
            <p className="font-display text-lg font-bold text-ink-950">Could not load orders</p>
            <p className="mx-auto mt-1.5 max-w-md text-sm text-ink-500">
              {ordersQuery.error instanceof ApiClientError
                ? ordersQuery.error.message
                : 'Please check your connection and try again.'}
            </p>
            <Button
              variant="outline"
              size="sm"
              className="mt-4"
              onClick={() => void ordersQuery.refetch()}
              leftIcon={<RefreshCw className="h-4 w-4" />}
            >
              Try again
            </Button>
          </div>
        )}

        {/* Empty */}
        {!ordersQuery.isLoading && !ordersQuery.isError && orders.length === 0 && (
          <div className="px-6 py-16 text-center">
            <ShoppingBag className="mx-auto h-9 w-9 text-ink-300" />
            <h3 className="mt-3 font-display text-lg font-bold text-ink-950">
              {statusFilter === 'ALL' && paymentFilter === 'ALL'
                ? 'No orders yet'
                : 'No orders match these filters'}
            </h3>
            <p className="mt-1 text-sm text-ink-500">
              {statusFilter === 'ALL' && paymentFilter === 'ALL'
                ? 'Incoming customer orders will appear here automatically.'
                : 'Try adjusting the order or payment filter to see more orders.'}
            </p>
            {(statusFilter !== 'ALL' || paymentFilter !== 'ALL') && (
              <Button
                variant="outline"
                size="sm"
                className="mt-4"
                onClick={() => {
                  setStatusFilter('ALL');
                  setPaymentFilter('ALL');
                  setPage(0);
                }}
              >
                Clear filters
              </Button>
            )}
          </div>
        )}

        {/* Orders table (desktop) & cards (mobile) */}
        {!ordersQuery.isLoading && !ordersQuery.isError && orders.length > 0 && (
          <>
            <div className="hidden overflow-x-auto md:block">
              <table className="w-full min-w-[820px] text-left text-sm">
                <thead>
                  <tr className="border-b border-cream-200 text-xs font-semibold uppercase tracking-wider text-ink-400">
                    <th className="px-6 py-3.5">Order</th>
                    <th className="px-4 py-3.5">Items</th>
                    <th className="px-4 py-3.5">Total</th>
                    <th className="px-4 py-3.5">Status</th>
                    <th className="px-4 py-3.5">Payment</th>
                    <th className="px-6 py-3.5 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-cream-100">
                  {orders.map((order) => {
                    const canAccept =
                      order.status === 'PLACED' && order.paymentStatus === 'PAID';
                    const isAwaitingPayment =
                      order.status === 'PLACED' && order.paymentStatus !== 'PAID';
                    const canMarkReady = order.status === 'ACCEPTED';

                    return (
                      <tr key={order.id} className="transition hover:bg-cream-50/70">
                        <td className="px-6 py-4">
                          <p className="font-mono text-xs font-bold text-ink-950">
                            #{shortId(order.id)}
                          </p>
                          <p className="mt-0.5 text-[11px] text-ink-500">
                            {formatDateTime(order.createdAt)}
                          </p>
                        </td>
                        <td className="px-4 py-4">
                          <p className="max-w-xs truncate text-xs font-medium text-ink-800">
                            {summarizeItems(order)}
                          </p>
                          <p className="mt-0.5 max-w-xs truncate text-[11px] text-ink-500">
                            {order.deliveryAddress}
                          </p>
                        </td>
                        <td className="px-4 py-4 font-display text-sm font-bold tabular-nums text-ink-950">
                          {formatMoney(order.totalAmount, order.currency)}
                        </td>
                        <td className="px-4 py-4">
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${ORDER_STATUS_BADGE[order.status]}`}
                          >
                            {formatOrderStatus(order.status)}
                          </span>
                          {order.status === 'READY' && (
                            <p className="mt-1 text-[11px] text-ink-500">
                              {formatDispatchLabel(order.dispatchStatus)}
                            </p>
                          )}
                        </td>
                        <td className="px-4 py-4">
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${PAYMENT_STATUS_BADGE[order.paymentStatus]}`}
                          >
                            {formatPaymentStatus(order.paymentStatus)}
                          </span>
                        </td>
                        <td className="px-6 py-4">
                          <div className="flex items-center justify-end gap-2">
                            <Button
                              size="sm"
                              variant="ghost"
                              leftIcon={<Eye className="h-3.5 w-3.5" />}
                              onClick={() => {
                                setActionError(null);
                                setSelectedOrderId(order.id);
                              }}
                            >
                              Details
                            </Button>

                            {canAccept && (
                              <Button
                                size="sm"
                                isLoading={isRowUpdating(order.id, 'ACCEPTED')}
                                disabled={transitionMutation.isPending}
                                onClick={() => handleTransition(order.id, 'ACCEPTED')}
                              >
                                Accept
                              </Button>
                            )}

                            {isAwaitingPayment && (
                              <span className="rounded-lg bg-cream-100 px-2.5 py-1.5 text-[11px] font-medium text-ink-500">
                                Awaiting payment
                              </span>
                            )}

                            {canMarkReady && (
                              <Button
                                size="sm"
                                variant="secondary"
                                isLoading={isRowUpdating(order.id, 'READY')}
                                disabled={transitionMutation.isPending}
                                onClick={() => handleTransition(order.id, 'READY')}
                              >
                                Mark ready
                              </Button>
                            )}
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            {/* Mobile cards */}
            <div className="divide-y divide-cream-100 md:hidden">
              {orders.map((order) => {
                const canAccept = order.status === 'PLACED' && order.paymentStatus === 'PAID';
                const isAwaitingPayment =
                  order.status === 'PLACED' && order.paymentStatus !== 'PAID';
                const canMarkReady = order.status === 'ACCEPTED';

                return (
                  <div key={order.id} className="space-y-3 p-4">
                    <div className="flex items-start justify-between gap-3">
                      <div>
                        <p className="font-mono text-xs font-bold text-ink-950">
                          #{shortId(order.id)}
                        </p>
                        <p className="mt-0.5 text-[11px] text-ink-500">
                          {formatDateTime(order.createdAt)}
                        </p>
                      </div>
                      <p className="font-display text-base font-extrabold tabular-nums text-ink-950">
                        {formatMoney(order.totalAmount, order.currency)}
                      </p>
                    </div>

                    <p className="text-xs font-medium text-ink-800">{summarizeItems(order)}</p>

                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${ORDER_STATUS_BADGE[order.status]}`}
                      >
                        {formatOrderStatus(order.status)}
                      </span>
                      <span
                        className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${PAYMENT_STATUS_BADGE[order.paymentStatus]}`}
                      >
                        {formatPaymentStatus(order.paymentStatus)}
                      </span>
                    </div>

                    <div className="flex flex-wrap items-center gap-2 pt-1">
                      <Button
                        size="sm"
                        variant="outline"
                        leftIcon={<Eye className="h-3.5 w-3.5" />}
                        onClick={() => {
                          setActionError(null);
                          setSelectedOrderId(order.id);
                        }}
                      >
                        Details
                      </Button>

                      {canAccept && (
                        <Button
                          size="sm"
                          isLoading={isRowUpdating(order.id, 'ACCEPTED')}
                          disabled={transitionMutation.isPending}
                          onClick={() => handleTransition(order.id, 'ACCEPTED')}
                        >
                          Accept order
                        </Button>
                      )}

                      {isAwaitingPayment && (
                        <span className="rounded-lg bg-cream-100 px-2.5 py-1.5 text-[11px] font-medium text-ink-500">
                          Awaiting payment before accepting
                        </span>
                      )}

                      {canMarkReady && (
                        <Button
                          size="sm"
                          variant="secondary"
                          isLoading={isRowUpdating(order.id, 'READY')}
                          disabled={transitionMutation.isPending}
                          onClick={() => handleTransition(order.id, 'READY')}
                        >
                          Mark ready
                        </Button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>

            {/* Pagination */}
            {totalPages > 1 && (
              <div className="flex items-center justify-between border-t border-cream-200 px-5 py-3.5 text-xs text-ink-600 sm:px-6">
                <span>
                  Page <strong>{page + 1}</strong> of <strong>{totalPages}</strong>
                </span>
                <div className="flex items-center gap-2">
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={page === 0 || ordersQuery.isFetching}
                    onClick={() => setPage((p) => Math.max(0, p - 1))}
                  >
                    Previous
                  </Button>
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={page + 1 >= totalPages || ordersQuery.isFetching}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Next
                  </Button>
                </div>
              </div>
            )}
          </>
        )}
      </div>

      {/* Order detail modal */}
      {selectedOrderId && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-ink-950/60 p-4 backdrop-blur-xs"
          onClick={() => {
            setSelectedOrderId(null);
            setActionError(null);
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="order-detail-title"
            className="max-h-[90vh] w-full max-w-2xl overflow-y-auto rounded-3xl bg-white p-6 shadow-2xl sm:p-7"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-4 border-b border-cream-200 pb-4">
              <div>
                <p className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                  Order details
                </p>
                <h2
                  id="order-detail-title"
                  className="mt-1 font-mono text-base font-bold text-ink-950 sm:text-lg"
                >
                  {selectedOrderId}
                </h2>
              </div>
              <button
                type="button"
                aria-label="Close order details"
                onClick={() => {
                  setSelectedOrderId(null);
                  setActionError(null);
                }}
                className="cursor-pointer rounded-xl p-2 text-ink-500 transition hover:bg-cream-100 hover:text-ink-900"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            {actionError && (
              <StatusBanner tone="error" title="Action could not be completed" className="mt-4">
                {actionError}
              </StatusBanner>
            )}

            {detailQuery.isLoading && (
              <div className="space-y-3 py-8">
                <div className="h-16 animate-pulse rounded-2xl bg-cream-100" />
                <div className="h-32 animate-pulse rounded-2xl bg-cream-100" />
              </div>
            )}

            {detailQuery.isError && !detailQuery.isLoading && (
              <div className="py-8 text-center">
                <p className="font-display text-base font-bold text-ink-950">
                  Could not load order details
                </p>
                <p className="mt-1 text-sm text-ink-500">
                  {detailQuery.error instanceof ApiClientError
                    ? detailQuery.error.message
                    : 'Please try again.'}
                </p>
              </div>
            )}

            {detailQuery.data && (
              <div className="mt-5 space-y-5">
                {/* Status pills */}
                <div className="flex flex-wrap items-center gap-2">
                  <span
                    className={`inline-flex rounded-full border px-3 py-1 text-xs font-semibold ${ORDER_STATUS_BADGE[detailQuery.data.status]}`}
                  >
                    {formatOrderStatus(detailQuery.data.status)}
                  </span>
                  <span
                    className={`inline-flex rounded-full border px-3 py-1 text-xs font-semibold ${PAYMENT_STATUS_BADGE[detailQuery.data.paymentStatus]}`}
                  >
                    Payment: {formatPaymentStatus(detailQuery.data.paymentStatus)}
                  </span>
                  <span className="inline-flex items-center gap-1.5 rounded-full border border-ink-200 bg-cream-50 px-3 py-1 text-xs font-semibold text-ink-700">
                    <Bike className="h-3.5 w-3.5" />
                    {formatDispatchLabel(detailQuery.data.dispatchStatus)}
                  </span>
                </div>

                {/* Unpaid warning when order is PLACED */}
                {detailQuery.data.status === 'PLACED' &&
                  detailQuery.data.paymentStatus !== 'PAID' && (
                    <StatusBanner tone="warning" title="Waiting for payment confirmation">
                      This order cannot be accepted until the customer&apos;s payment is confirmed.
                    </StatusBanner>
                  )}

                {/* Delivery details (strictly real backend fields only) */}
                <div className="grid gap-3 rounded-2xl border border-cream-200 bg-cream-50/70 p-4 sm:grid-cols-2">
                  <div className="sm:col-span-2">
                    <p className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                      <MapPin className="h-3.5 w-3.5" />
                      Delivery address
                    </p>
                    <p className="mt-1 text-sm font-medium text-ink-900">
                      {detailQuery.data.deliveryAddress}
                    </p>
                    {detailQuery.data.deliveryLatitude !== null &&
                      detailQuery.data.deliveryLongitude !== null && (
                        <p className="mt-0.5 font-mono text-[11px] text-ink-500">
                          {detailQuery.data.deliveryLatitude.toFixed(5)},{' '}
                          {detailQuery.data.deliveryLongitude.toFixed(5)}
                        </p>
                      )}
                  </div>
                  <div>
                    <p className="text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                      Placed at
                    </p>
                    <p className="mt-0.5 text-xs font-medium text-ink-800">
                      {formatDateTime(detailQuery.data.createdAt)}
                    </p>
                  </div>
                  <div>
                    <p className="text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                      Last updated
                    </p>
                    <p className="mt-0.5 text-xs font-medium text-ink-800">
                      {formatDateTime(detailQuery.data.updatedAt)}
                    </p>
                  </div>
                  {detailQuery.data.riderId && (
                    <div className="sm:col-span-2">
                      <p className="text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                        Assigned delivery partner ID
                      </p>
                      <p className="mt-0.5 font-mono text-xs text-ink-800">
                        {detailQuery.data.riderId}
                      </p>
                    </div>
                  )}
                </div>

                {/* Itemized order snapshot */}
                <div>
                  <h3 className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Items ({detailQuery.data.items.reduce((sum, i) => sum + i.quantity, 0)})
                  </h3>
                  <div className="mt-2 divide-y divide-cream-100 rounded-2xl border border-cream-200">
                    {detailQuery.data.items.map((item) => (
                      <div
                        key={item.id}
                        className="flex items-start justify-between gap-4 px-4 py-3 text-sm"
                      >
                        <div className="min-w-0">
                          <p className="font-semibold text-ink-950">
                            {item.quantity}× {item.itemName}
                          </p>
                          <p className="mt-0.5 text-xs text-ink-500">
                            {formatMoney(item.unitPrice, detailQuery.data.currency)} each
                            {item.menuItemId === null ? ' · Removed from menu' : ''}
                          </p>
                        </div>
                        <p className="shrink-0 font-semibold tabular-nums text-ink-950">
                          {formatMoney(item.lineTotal, detailQuery.data.currency)}
                        </p>
                      </div>
                    ))}
                    <div className="flex items-center justify-between bg-cream-50 px-4 py-3.5">
                      <span className="font-display text-sm font-bold text-ink-950">
                        Order total
                      </span>
                      <span className="font-display text-lg font-extrabold tabular-nums text-ink-950">
                        {formatMoney(detailQuery.data.totalAmount, detailQuery.data.currency)}
                      </span>
                    </div>
                  </div>
                </div>

                {/* Actions (strictly Accept when PLACED & PAID, Mark ready when ACCEPTED) */}
                <div className="flex flex-wrap items-center justify-end gap-3 border-t border-cream-200 pt-4">
                  <Button
                    variant="outline"
                    onClick={() => {
                      setSelectedOrderId(null);
                      setActionError(null);
                    }}
                  >
                    Close
                  </Button>

                  {detailQuery.data.status === 'PLACED' &&
                    detailQuery.data.paymentStatus === 'PAID' && (
                      <Button
                        isLoading={isRowUpdating(detailQuery.data.id, 'ACCEPTED')}
                        disabled={transitionMutation.isPending}
                        onClick={() => handleTransition(detailQuery.data.id, 'ACCEPTED')}
                      >
                        Accept order
                      </Button>
                    )}

                  {detailQuery.data.status === 'ACCEPTED' && (
                    <Button
                      variant="secondary"
                      isLoading={isRowUpdating(detailQuery.data.id, 'READY')}
                      disabled={transitionMutation.isPending}
                      onClick={() => handleTransition(detailQuery.data.id, 'READY')}
                    >
                      Mark ready for pickup
                    </Button>
                  )}
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
