import {
  ArrowLeft,
  ArrowRight,
  Crosshair,
  Loader2,
  MapPin,
  Minus,
  Plus,
  ShieldCheck,
  ShoppingBag,
  Store,
  Trash2,
} from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { createOrder } from '../api/orders';
import { useSelectedLocation } from '../components/AppLayout';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { VegBadge } from '../components/ui/VegBadge';
import { useAuth } from '../context/AuthContext';
import { MAX_ITEM_QTY, useCart } from '../context/CartContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import { formatMoney } from '../lib/format';
import type { CreateOrderRequest } from '../types/api';

function generateIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `ord-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`;
}

function buildPayloadFingerprint(payload: CreateOrderRequest): string {
  const sortedItems = [...payload.items]
    .sort((a, b) => a.menuItemId.localeCompare(b.menuItemId))
    .map((item) => `${item.menuItemId}:${item.quantity}`)
    .join(',');
  return JSON.stringify({
    r: payload.restaurantId,
    i: sortedItems,
    a: (payload.deliveryAddress ?? '').trim(),
    lat: payload.deliveryLatitude ?? null,
    lng: payload.deliveryLongitude ?? null,
  });
}

export function CheckoutPage() {
  const { user, isAuthenticated, isRestoring } = useAuth();
  const {
    cart,
    estimatedSubtotal,
    incrementItem,
    decrementItem,
    removeItem,
    clearCart,
  } = useCart();
  const { currentLocation, openLocationModal } = useSelectedLocation();
  const { notify } = useToast();
  const navigate = useNavigate();

  const [deliveryAddress, setDeliveryAddress] = useState(
    () => currentLocation?.formattedFull ?? ''
  );
  const [deliveryCoords, setDeliveryCoords] = useState<{ lat: number; lng: number } | null>(() => {
    if (
      currentLocation &&
      typeof currentLocation.latitude === 'number' &&
      typeof currentLocation.longitude === 'number'
    ) {
      return { lat: currentLocation.latitude, lng: currentLocation.longitude };
    }
    return null;
  });
  const [addressError, setAddressError] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [gpsLoading, setGpsLoading] = useState(false);
  const [gpsNotice, setGpsNotice] = useState<string | null>(null);

  // One stable Idempotency-Key per exact request fingerprint (safe retries / double-clicks)
  const idempotencyRef = useRef<{ fingerprint: string; key: string } | null>(null);

  useEffect(() => {
    if (currentLocation?.formattedFull && !deliveryAddress.trim()) {
      setDeliveryAddress(currentLocation.formattedFull);
      if (
        typeof currentLocation.latitude === 'number' &&
        typeof currentLocation.longitude === 'number'
      ) {
        setDeliveryCoords({ lat: currentLocation.latitude, lng: currentLocation.longitude });
      }
    }
  }, [currentLocation, deliveryAddress]);

  const isCustomer = Boolean(user?.roles.includes('CUSTOMER'));
  const isVerifiedActive = Boolean(user && user.status === 'ACTIVE' && user.emailVerified);

  const previewPayload = useMemo<CreateOrderRequest | null>(() => {
    if (!cart || cart.items.length === 0) return null;
    const base: CreateOrderRequest = {
      restaurantId: cart.restaurantId,
      items: cart.items.map((item) => ({
        menuItemId: item.menuItemId,
        quantity: item.quantity,
      })),
      deliveryAddress: deliveryAddress.trim(),
    };
    if (deliveryCoords) {
      base.deliveryLatitude = Number(deliveryCoords.lat.toFixed(6));
      base.deliveryLongitude = Number(deliveryCoords.lng.toFixed(6));
    }
    return base;
  }, [cart, deliveryAddress, deliveryCoords]);

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-5xl px-4 py-12 sm:px-6">
        <div className="h-64 animate-pulse rounded-3xl bg-cream-200/70" />
      </div>
    );
  }

  if (!cart || cart.items.length === 0) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
          <ShoppingBag className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Your cart is empty</h1>
        <p className="mt-2 text-sm text-ink-500">
          Browse local kitchens and add dishes to your cart before heading to checkout.
        </p>
        <Link to="/#restaurants" className="mt-6 inline-block">
          <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Browse restaurants</Button>
        </Link>
      </div>
    );
  }

  const handleCaptureGps = () => {
    if (!('geolocation' in navigator)) {
      setGpsNotice('Location detection is not supported in this browser.');
      return;
    }
    setGpsNotice(null);
    setGpsLoading(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setDeliveryCoords({
          lat: Number(pos.coords.latitude.toFixed(6)),
          lng: Number(pos.coords.longitude.toFixed(6)),
        });
        setGpsLoading(false);
        setGpsNotice('Location coordinates attached for smoother rider navigation.');
      },
      (err) => {
        setGpsLoading(false);
        setGpsNotice(
          err.code === err.PERMISSION_DENIED
            ? 'Location permission was denied. You can still place your order with your street address.'
            : 'Could not detect location coordinates right now.'
        );
      },
      { enableHighAccuracy: true, timeout: 10_000 }
    );
  };

  const handlePlaceOrder = async (event: React.FormEvent) => {
    event.preventDefault();
    if (submitting || !previewPayload) return;

    setSubmitError(null);
    const trimmedAddress = deliveryAddress.trim();
    if (!trimmedAddress) {
      setAddressError('Please enter your complete delivery address.');
      return;
    }
    if (trimmedAddress.length > 500) {
      setAddressError('Delivery address must be 500 characters or fewer.');
      return;
    }
    setAddressError(null);

    const fingerprint = buildPayloadFingerprint(previewPayload);
    if (!idempotencyRef.current || idempotencyRef.current.fingerprint !== fingerprint) {
      idempotencyRef.current = {
        fingerprint,
        key: generateIdempotencyKey(),
      };
    }

    setSubmitting(true);
    try {
      const result = await createOrder(previewPayload, idempotencyRef.current.key);
      clearCart();
      idempotencyRef.current = null;
      notify(
        'success',
        result.replayed ? 'Existing order confirmed' : 'Order placed!',
        result.replayed
          ? 'Your duplicate request safely returned your existing order.'
          : 'Continue below to start your payment.'
      );
      navigate(`/orders/${result.order.id}?checkout=1`, { replace: true });
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.code === 'IDEMPOTENCY_KEY_CONFLICT') {
          idempotencyRef.current = null;
        }
        setSubmitError(err.message);
      } else {
        setSubmitError(
          'Could not place your order right now. Retrying will safely reuse the same order request.'
        );
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="mx-auto max-w-6xl px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      <Link
        to={`/restaurants/${cart.restaurantId}`}
        className="inline-flex items-center gap-1.5 text-sm font-semibold text-ink-600 transition hover:text-tomato-600"
      >
        <ArrowLeft className="h-4 w-4" />
        Back to {cart.restaurantName}
      </Link>

      <h1 className="mt-4 font-display text-3xl font-extrabold tracking-tight text-ink-950">
        Checkout
      </h1>
      <p className="mt-1 text-sm text-ink-500">
        Review your dishes and confirm your delivery address before placing your order.
      </p>

      {/* Account eligibility gates */}
      {!isAuthenticated && (
        <StatusBanner tone="warning" title="Sign in required to place your order" className="mt-6">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            <span>Your cart is saved. Log in or create a customer account to complete checkout.</span>
            <div className="flex gap-2">
              <Link to="/login">
                <Button size="sm" variant="outline">
                  Log in
                </Button>
              </Link>
              <Link to="/signup">
                <Button size="sm">Create account</Button>
              </Link>
            </div>
          </div>
        </StatusBanner>
      )}

      {isAuthenticated && user && !isCustomer && (
        <StatusBanner tone="error" title="Customer account required" className="mt-6">
          Placing food orders requires a customer role on your account.
        </StatusBanner>
      )}

      {isAuthenticated && user && isCustomer && !isVerifiedActive && (
        <StatusBanner tone="warning" title="Verify your email before ordering" className="mt-6">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            <span>
              {user.status === 'SUSPENDED'
                ? 'Your account is currently suspended and cannot place orders.'
                : `Confirm ${user.email} to unlock ordering.`}
            </span>
            {user.status !== 'SUSPENDED' && (
              <Link to="/verify-email">
                <Button size="sm">Verify email</Button>
              </Link>
            )}
          </div>
        </StatusBanner>
      )}

      <div className="mt-8 grid gap-8 lg:grid-cols-12">
        {/* Delivery details form */}
        <form
          onSubmit={handlePlaceOrder}
          noValidate
          className="space-y-6 lg:col-span-7"
        >
          <section className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-7">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-tomato-50 text-tomato-500">
                  <MapPin className="h-5 w-5" />
                </span>
                <div>
                  <h2 className="font-display text-lg font-bold text-ink-950">Delivery address</h2>
                  <p className="text-xs text-ink-500">Where should the rider bring your food?</p>
                </div>
              </div>
              <Button size="sm" variant="outline" onClick={openLocationModal}>
                Use location picker
              </Button>
            </div>

            <div className="mt-5">
              <label
                htmlFor="delivery-address"
                className="mb-1.5 block text-sm font-semibold text-ink-900"
              >
                Full street address
              </label>
              <textarea
                id="delivery-address"
                rows={3}
                maxLength={500}
                value={deliveryAddress}
                onChange={(e) => {
                  setDeliveryAddress(e.target.value);
                  setAddressError(null);
                }}
                placeholder="Flat / House No., Building, Street, Landmark, Area, City, PIN code"
                className={`w-full rounded-xl border bg-white px-3.5 py-2.5 text-sm text-ink-950 placeholder:text-ink-400 focus:outline-none focus:ring-2 focus:ring-tomato-500/20 ${
                  addressError
                    ? 'border-tomato-500 focus:border-tomato-600'
                    : 'border-ink-200 focus:border-tomato-500'
                }`}
              />
              {addressError && (
                <p className="mt-1.5 text-xs font-medium text-tomato-600" role="alert">
                  {addressError}
                </p>
              )}
            </div>

            <div className="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-ink-200/70 bg-cream-50 px-4 py-3">
              <div className="text-xs text-ink-600">
                {deliveryCoords ? (
                  <span className="font-semibold text-herb-700">
                    Coordinates attached: {deliveryCoords.lat.toFixed(4)},{' '}
                    {deliveryCoords.lng.toFixed(4)}
                  </span>
                ) : (
                  <span>Optional: attach GPS coordinates to help your rider navigate faster.</span>
                )}
              </div>
              <div className="flex items-center gap-2">
                {deliveryCoords && (
                  <button
                    type="button"
                    onClick={() => setDeliveryCoords(null)}
                    className="cursor-pointer text-xs font-semibold text-ink-500 hover:text-tomato-600"
                  >
                    Clear
                  </button>
                )}
                <Button
                  size="sm"
                  variant="outline"
                  isLoading={gpsLoading}
                  leftIcon={gpsLoading ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Crosshair className="h-3.5 w-3.5" />}
                  onClick={handleCaptureGps}
                >
                  Attach GPS
                </Button>
              </div>
            </div>
            {gpsNotice && <p className="mt-2 text-xs text-ink-500">{gpsNotice}</p>}
          </section>

          <section className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-7">
            <div className="flex items-center gap-3">
              <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-herb-50 text-herb-600">
                <ShieldCheck className="h-5 w-5" />
              </span>
              <div>
                <h2 className="font-display text-lg font-bold text-ink-950">How payment works</h2>
                <p className="text-xs text-ink-500">Two clear steps so you’re never double-charged.</p>
              </div>
            </div>
            <ol className="mt-4 space-y-2.5 text-sm text-ink-600">
              <li>
                <strong className="text-ink-900">1. Place order:</strong> We confirm live item
                availability and lock in the official restaurant total.
              </li>
              <li>
                <strong className="text-ink-900">2. Complete payment:</strong> On the next screen,
                start a payment attempt. Your order stays pending until confirmed by our payment
                provider.
              </li>
            </ol>
          </section>

          {submitError && <StatusBanner tone="error">{submitError}</StatusBanner>}

          <Button
            type="submit"
            size="lg"
            className="w-full"
            isLoading={submitting}
            disabled={!isAuthenticated || !isCustomer || !isVerifiedActive || submitting}
            rightIcon={<ArrowRight className="h-4 w-4" />}
          >
            Place order &amp; continue to payment
          </Button>
        </form>

        {/* Order summary */}
        <aside className="lg:col-span-5">
          <div className="sticky top-24 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-card)]">
            <div className="flex items-center gap-2.5 border-b border-cream-100 pb-4">
              <Store className="h-5 w-5 text-tomato-500" />
              <div className="min-w-0">
                <p className="text-[11px] font-semibold uppercase tracking-wider text-ink-400">
                  Ordering from
                </p>
                <p className="truncate font-display text-base font-extrabold text-ink-950">
                  {cart.restaurantName}
                </p>
              </div>
            </div>

            <ul className="divide-y divide-cream-100 py-2">
              {cart.items.map((item) => (
                <li key={item.menuItemId} className="flex items-center justify-between gap-3 py-3">
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2">
                      <VegBadge isVeg={item.isVeg} />
                      <p className="truncate text-sm font-semibold text-ink-900">{item.name}</p>
                    </div>
                    <p className="mt-0.5 text-xs text-ink-500">
                      {formatMoney(item.displayUnitPrice, cart.currency)} each
                    </p>
                  </div>

                  <div className="flex items-center gap-2">
                    <div className="inline-flex items-center rounded-lg border border-ink-200 bg-cream-50">
                      <button
                        type="button"
                        onClick={() => decrementItem(item.menuItemId)}
                        aria-label={`Decrease quantity of ${item.name}`}
                        className="flex h-7 w-7 cursor-pointer items-center justify-center text-ink-700 hover:bg-cream-200/70"
                      >
                        <Minus className="h-3 w-3" />
                      </button>
                      <span className="min-w-[1.6rem] text-center text-xs font-bold">
                        {item.quantity}
                      </span>
                      <button
                        type="button"
                        disabled={item.quantity >= MAX_ITEM_QTY}
                        onClick={() => incrementItem(item.menuItemId)}
                        aria-label={`Increase quantity of ${item.name}`}
                        className="flex h-7 w-7 cursor-pointer items-center justify-center text-ink-700 hover:bg-cream-200/70 disabled:opacity-40"
                      >
                        <Plus className="h-3 w-3" />
                      </button>
                    </div>

                    <span className="w-16 text-right font-display text-sm font-bold text-ink-900">
                      {formatMoney(item.displayUnitPrice * item.quantity, cart.currency)}
                    </span>

                    <button
                      type="button"
                      onClick={() => removeItem(item.menuItemId)}
                      aria-label={`Remove ${item.name}`}
                      className="rounded p-1 text-ink-400 hover:text-tomato-600"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </li>
              ))}
            </ul>

            <div className="border-t border-cream-200 pt-4">
              <div className="flex items-baseline justify-between">
                <span className="text-sm font-semibold text-ink-700">Estimated total</span>
                <span className="font-display text-xl font-extrabold text-ink-950">
                  {formatMoney(estimatedSubtotal, cart.currency)}
                </span>
              </div>
              <p className="mt-2 text-xs leading-relaxed text-ink-500">
                Prices shown are a preview from the menu. The restaurant’s confirmed total is
                calculated when your order is placed.
              </p>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}
