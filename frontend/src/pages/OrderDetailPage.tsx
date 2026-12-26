import {
  AlertCircle,
  ArrowLeft,
  CheckCircle2,
  Clock,
  CreditCard,
  MapPin,
  Package,
  RefreshCw,
  ShieldAlert,
  Store,
} from 'lucide-react';
import { useCallback } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { getMyOrder } from '../api/orders';
import { getOrderPayments, initiatePayment } from '../api/payments';
import { getRestaurant } from '../api/restaurants';
import { LiveTrackingPanel } from '../components/LiveTrackingPanel';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { useOrderTracking } from '../hooks/useOrderTracking';
import { ApiClientError } from '../lib/apiClient';
import {
  formatDateTime,
  formatMoney,
  formatOrderStatus,
  formatPaymentRecordStatus,
  formatPaymentStatus,
} from '../lib/format';
import type { OrderStatus, PaymentStatus } from '../types/api';

const ORDER_STEPS: OrderStatus[] = ['PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED'];

function paymentBadgeClass(status: PaymentStatus): string {
  if (status === 'PAID') return 'bg-herb-50 text-herb-700 border-herb-100';
  if (status === 'FAILED') return 'bg-tomato-50 text-tomato-700 border-tomato-200';
  return 'bg-saffron-50 text-amber-900 border-saffron-100';
}

export function OrderDetailPage() {
  const { orderId = '' } = useParams<{ orderId: string }>();
  const [searchParams] = useSearchParams();
  const fromCheckout = searchParams.get('checkout') === '1';

  const { user, isAuthenticated, isRestoring, logout } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const isCustomer = Boolean(isAuthenticated && user?.roles.includes('CUSTOMER'));

  const handleStatusAdvance = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ['my-order', orderId] });
    void queryClient.invalidateQueries({ queryKey: ['order-payments', orderId] });
    void queryClient.invalidateQueries({ queryKey: ['my-orders'] });
  }, [queryClient, orderId]);

  const orderQuery = useQuery({
    queryKey: ['my-order', orderId],
    queryFn: ({ signal }) => getMyOrder(orderId, signal),
    enabled: isCustomer && Boolean(orderId),
  });

  const { tracking, reconnect } = useOrderTracking({
    orderId,
    enabled: isCustomer && Boolean(orderId) && Boolean(orderQuery.data),
    initialStatus: orderQuery.data?.status,
    onStatusAdvance: handleStatusAdvance,
    onUnauthorized: logout,
  });

  const paymentsQuery = useQuery({
    queryKey: ['order-payments', orderId],
    queryFn: ({ signal }) => getOrderPayments(orderId, signal),
    enabled: isCustomer && Boolean(orderId),
    refetchInterval: (query) => {
      const data = query.state.data;
      if (!data || data.paymentStatus !== 'PENDING') return false;
      // Keep light payment polling while PENDING (webhook doesn't emit a standalone SSE event)
      return tracking.connectionState === 'live' ? 10_000 : 5_000;
    },
  });

  const restaurantId = orderQuery.data?.restaurantId;
  const restaurantQuery = useQuery({
    queryKey: ['restaurant', restaurantId],
    queryFn: ({ signal }) => getRestaurant(restaurantId!, signal),
    enabled: Boolean(restaurantId),
    staleTime: 60_000,
  });

  const initiateMutation = useMutation({
    mutationFn: () => initiatePayment(orderId),
    onSuccess: (payment) => {
      void queryClient.invalidateQueries({ queryKey: ['order-payments', orderId] });
      void queryClient.invalidateQueries({ queryKey: ['my-order', orderId] });
      notify(
        'info',
        `Payment attempt #${payment.attemptNumber} ready`,
        'Waiting for payment confirmation from the payment provider.'
      );
    },
    onError: (err) => {
      notify(
        'error',
        'Could not start payment',
        err instanceof ApiClientError ? err.message : 'Please try again shortly.'
      );
    },
  });

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-4xl px-4 py-12 sm:px-6">
        <div className="h-64 animate-pulse rounded-3xl bg-cream-200/70" />
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <Package className="mx-auto h-10 w-10 text-tomato-500" />
        <h1 className="mt-4 font-display text-2xl font-bold text-ink-950">Sign in to view your order</h1>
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
        <h1 className="mt-4 font-display text-2xl font-bold text-ink-950">Customer access required</h1>
        <p className="mt-2 text-sm text-ink-500">
          Switch to your customer account to view order details and payment status.
        </p>
        <Link to="/" className="mt-6 inline-block">
          <Button variant="outline">Go home</Button>
        </Link>
      </div>
    );
  }

  if (orderQuery.isLoading) {
    return (
      <div className="mx-auto max-w-4xl px-4 py-12 sm:px-6">
        <div className="h-44 animate-pulse rounded-3xl bg-cream-200/70" />
        <div className="mt-6 h-64 animate-pulse rounded-3xl bg-cream-100" />
      </div>
    );
  }

  if (orderQuery.isError || !orderQuery.data) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <AlertCircle className="mx-auto h-10 w-10 text-tomato-500" />
        <h1 className="mt-4 font-display text-2xl font-bold text-ink-950">Order not found</h1>
        <p className="mt-2 text-sm text-ink-500">
          {orderQuery.error instanceof ApiClientError
            ? orderQuery.error.message
            : 'We could not load this order.'}
        </p>
        <Link to="/orders" className="mt-6 inline-block">
          <Button variant="outline">Back to my orders</Button>
        </Link>
      </div>
    );
  }

  const order = orderQuery.data;
  const effectiveStatus = tracking.status ?? order.status;
  const effectivePaymentStatus =
    tracking.paymentStatus === 'PAID'
      ? 'PAID'
      : (paymentsQuery.data?.paymentStatus ?? tracking.paymentStatus ?? order.paymentStatus);
  const attempts = paymentsQuery.data?.attempts ?? [];
  const activeStepIdx = ORDER_STEPS.indexOf(effectiveStatus);
  const hasPendingAttempt = attempts.some((a) => a.status === 'PENDING');

  const handleRefresh = () => {
    void orderQuery.refetch();
    void paymentsQuery.refetch();
    if (effectiveStatus !== 'DELIVERED') {
      reconnect();
    }
  };

  return (
    <div className="mx-auto max-w-4xl px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <Link
          to="/orders"
          className="inline-flex items-center gap-1.5 text-sm font-semibold text-ink-600 transition hover:text-tomato-600"
        >
          <ArrowLeft className="h-4 w-4" />
          All orders
        </Link>
        <Button
          size="sm"
          variant="outline"
          isLoading={orderQuery.isFetching || paymentsQuery.isFetching}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={handleRefresh}
        >
          Refresh status
        </Button>
      </div>

      {fromCheckout && effectivePaymentStatus !== 'PAID' && (
        <StatusBanner tone="success" title="Order received!" className="mt-5">
          Your items and confirmed total of{' '}
          <strong>{formatMoney(order.totalAmount, order.currency)}</strong> are saved. Complete
          payment below so the restaurant can accept and begin preparing your order.
        </StatusBanner>
      )}

      {/* Order header & progress */}
      <section className="mt-5 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-card)] sm:p-8">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <p className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Placed {formatDateTime(order.createdAt)}
            </p>
            <h1 className="mt-1 font-display text-2xl font-extrabold text-ink-950 sm:text-3xl">
              {formatOrderStatus(effectiveStatus)}
            </h1>
            <p className="mt-1 flex items-center gap-1.5 text-sm text-ink-600">
              <Store className="h-4 w-4 text-tomato-500" />
              {restaurantQuery.data?.restaurantName ?? 'Restaurant order'}
            </p>
          </div>
          <span
            className={`inline-flex rounded-full border px-3.5 py-1 text-xs font-bold ${paymentBadgeClass(effectivePaymentStatus)}`}
          >
            {formatPaymentStatus(effectivePaymentStatus)}
          </span>
        </div>

        {/* Simple customer progress bar */}
        <ol className="mt-7 grid grid-cols-5 gap-2">
          {ORDER_STEPS.map((step, idx) => {
            const done = idx <= activeStepIdx;
            return (
              <li key={step} className="text-center">
                <div
                  className={`h-2 rounded-full transition-colors ${
                    done ? 'bg-tomato-500' : 'bg-cream-200'
                  }`}
                />
                <p
                  className={`mt-2 text-[11px] font-semibold ${
                    done ? 'text-ink-900' : 'text-ink-400'
                  }`}
                >
                  {formatOrderStatus(step)}
                </p>
              </li>
            );
          })}
        </ol>
      </section>

      {/* Live SSE order tracking panel */}
      <LiveTrackingPanel
        tracking={tracking}
        fallbackStatus={effectiveStatus}
        onReconnect={reconnect}
      />

      {/* Payment section */}
      <section className="mt-6 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-8">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="flex items-center gap-3">
            <span
              className={`flex h-11 w-11 items-center justify-center rounded-2xl ${
                effectivePaymentStatus === 'PAID'
                  ? 'bg-herb-50 text-herb-600'
                  : effectivePaymentStatus === 'FAILED'
                    ? 'bg-tomato-50 text-tomato-600'
                    : 'bg-saffron-50 text-saffron-500'
              }`}
            >
              {effectivePaymentStatus === 'PAID' ? (
                <CheckCircle2 className="h-5 w-5" />
              ) : (
                <CreditCard className="h-5 w-5" />
              )}
            </span>
            <div>
              <h2 className="font-display text-xl font-bold text-ink-950">Payment</h2>
              <p className="text-sm text-ink-500">
                Total due: <strong className="text-ink-950">{formatMoney(order.totalAmount, order.currency)}</strong>
              </p>
            </div>
          </div>

          {effectivePaymentStatus !== 'PAID' && (
            <Button
              size="md"
              isLoading={initiateMutation.isPending}
              onClick={() => initiateMutation.mutate()}
              leftIcon={<CreditCard className="h-4 w-4" />}
            >
              {effectivePaymentStatus === 'FAILED'
                ? 'Retry payment'
                : hasPendingAttempt
                  ? 'Refresh payment attempt'
                  : 'Initiate payment'}
            </Button>
          )}
        </div>

        <div className="mt-5">
          {effectivePaymentStatus === 'PAID' && (
            <StatusBanner tone="success" title="Payment confirmed">
              Your payment has been confirmed. The restaurant can now accept and prepare your order.
            </StatusBanner>
          )}

          {effectivePaymentStatus === 'PENDING' && (
            <StatusBanner tone="warning" title="Awaiting payment confirmation">
              {hasPendingAttempt
                ? 'Your payment attempt is created and awaiting confirmation from the payment provider. This page refreshes automatically — we never mark an order paid until confirmation is received.'
                : 'Click "Initiate payment" above to create your payment attempt. Your order will remain awaiting confirmation until the payment provider confirms payment.'}
            </StatusBanner>
          )}

          {effectivePaymentStatus === 'FAILED' && (
            <StatusBanner tone="error" title="Previous payment attempt failed">
              Your last payment attempt did not succeed. Click "Retry payment" above to start a new
              attempt — all prior attempts stay recorded below.
            </StatusBanner>
          )}
        </div>

        {attempts.length > 0 && (
          <div className="mt-6">
            <h3 className="text-xs font-bold uppercase tracking-wider text-ink-400">
              Payment attempts ({attempts.length})
            </h3>
            <ul className="mt-3 divide-y divide-cream-100 rounded-2xl border border-ink-200/80">
              {attempts.map((attempt) => (
                <li
                  key={attempt.paymentId}
                  className="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5 text-sm"
                >
                  <div>
                    <p className="font-semibold text-ink-900">
                      Attempt #{attempt.attemptNumber} ·{' '}
                      {formatMoney(attempt.amount, attempt.currency)}
                    </p>
                    <p className="mt-0.5 flex items-center gap-1.5 text-xs text-ink-500">
                      <Clock className="h-3 w-3" />
                      {formatDateTime(attempt.createdAt)} · Provider: {attempt.provider}
                    </p>
                  </div>
                  <span
                    className={`rounded-full px-2.5 py-0.5 text-xs font-bold ${
                      attempt.status === 'SUCCEEDED'
                        ? 'bg-herb-50 text-herb-700'
                        : attempt.status === 'FAILED'
                          ? 'bg-tomato-50 text-tomato-700'
                          : 'bg-saffron-50 text-amber-900'
                    }`}
                  >
                    {formatPaymentRecordStatus(attempt.status)}
                  </span>
                </li>
              ))}
            </ul>
          </div>
        )}
      </section>

      {/* Items & delivery address */}
      <div className="mt-6 grid gap-6 md:grid-cols-12">
        <section className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] md:col-span-7">
          <h2 className="font-display text-lg font-bold text-ink-950">Order items</h2>
          <ul className="mt-4 divide-y divide-cream-100">
            {order.items.map((item) => (
              <li key={item.id} className="flex items-start justify-between gap-3 py-3 text-sm">
                <div>
                  <p className="font-semibold text-ink-900">
                    {item.quantity} × {item.itemName}
                  </p>
                  <p className="text-xs text-ink-500">
                    {formatMoney(item.unitPrice, order.currency)} each
                  </p>
                </div>
                <p className="font-display font-bold text-ink-900">
                  {formatMoney(item.lineTotal, order.currency)}
                </p>
              </li>
            ))}
          </ul>
          <div className="mt-3 flex items-baseline justify-between border-t border-cream-200 pt-4">
            <span className="text-sm font-bold text-ink-900">Confirmed total</span>
            <span className="font-display text-xl font-extrabold text-ink-950">
              {formatMoney(order.totalAmount, order.currency)}
            </span>
          </div>
        </section>

        <section className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] md:col-span-5">
          <h2 className="flex items-center gap-2 font-display text-lg font-bold text-ink-950">
            <MapPin className="h-4 w-4 text-tomato-500" />
            Delivery details
          </h2>
          <p className="mt-3 text-sm leading-relaxed text-ink-700">{order.deliveryAddress}</p>
          <div className="mt-5 border-t border-cream-100 pt-4 text-xs text-ink-500">
            <p>
              Order ID:{' '}
              <span className="font-mono text-ink-700">{order.id}</span>
            </p>
          </div>
        </section>
      </div>
    </div>
  );
}
