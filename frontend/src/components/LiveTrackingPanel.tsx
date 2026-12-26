import {
  Bike,
  CheckCircle2,
  Clock,
  Home,
  Navigation,
  RefreshCw,
  Store,
  Wifi,
  WifiOff,
} from 'lucide-react';
import type { LiveTrackingState } from '../hooks/useOrderTracking';
import { formatDateTime } from '../lib/format';
import type { OrderStatus } from '../types/api';
import { Button } from './ui/Button';
import { StatusBanner } from './ui/StatusBanner';

interface LiveTrackingPanelProps {
  tracking: LiveTrackingState;
  fallbackStatus: OrderStatus;
  onReconnect: () => void;
}

function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const rad = Math.PI / 180;
  const dLat = (lat2 - lat1) * rad;
  const dLng = (lng2 - lng1) * rad;
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLng / 2) ** 2;
  return 6371.0088 * (2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
}

function computeRiderProgressPercent(
  status: OrderStatus,
  tracking: LiveTrackingState
): number {
  if (status === 'DELIVERED') return 100;
  if (status === 'PLACED') return 6;
  if (status === 'ACCEPTED') return 22;
  if (status === 'READY') return tracking.rider ? 42 : 34;

  // PICKED_UP: interpolate proportionally between restaurant and delivery when coordinates exist
  const r = tracking.restaurant;
  const d = tracking.delivery;
  const loc = tracking.rider?.location;
  if (
    r &&
    r.lat !== null &&
    r.lng !== null &&
    d &&
    loc &&
    Number.isFinite(loc.lat) &&
    Number.isFinite(loc.lng)
  ) {
    const total = haversineKm(r.lat, r.lng, d.lat, d.lng);
    const remaining = haversineKm(loc.lat, loc.lng, d.lat, d.lng);
    if (total > 0.01) {
      const fraction = Math.max(0, Math.min(1, 1 - remaining / total));
      return Math.round(48 + fraction * 48);
    }
  }
  return 68;
}

export function LiveTrackingPanel({
  tracking,
  fallbackStatus,
  onReconnect,
}: LiveTrackingPanelProps) {
  const status = tracking.status ?? fallbackStatus;
  const progressPct = computeRiderProgressPercent(status, tracking);
  const rider = tracking.rider;
  const hasLocation = Boolean(rider?.location);
  const hasDeliveryCoords = Boolean(tracking.delivery);

  const badge = (() => {
    switch (tracking.connectionState) {
      case 'live':
        return {
          text: 'Live updates',
          classes: 'bg-herb-50 text-herb-700 border-herb-100',
          dot: 'bg-herb-600 animate-pulse',
          icon: Wifi,
        };
      case 'completed':
        return {
          text: 'Delivery complete',
          classes: 'bg-herb-50 text-herb-700 border-herb-100',
          dot: 'bg-herb-600',
          icon: CheckCircle2,
        };
      case 'reconnecting':
        return {
          text: 'Reconnecting…',
          classes: 'bg-saffron-50 text-amber-900 border-saffron-100',
          dot: 'bg-saffron-500 animate-pulse',
          icon: RefreshCw,
        };
      case 'degraded':
        return {
          text: 'Limited live updates',
          classes: 'bg-saffron-50 text-amber-900 border-saffron-100',
          dot: 'bg-saffron-500',
          icon: WifiOff,
        };
      case 'error':
        return {
          text: 'Updates paused',
          classes: 'bg-tomato-50 text-tomato-700 border-tomato-200',
          dot: 'bg-tomato-500',
          icon: WifiOff,
        };
      default:
        return {
          text: 'Connecting…',
          classes: 'bg-cream-100 text-ink-600 border-ink-200',
          dot: 'bg-ink-400 animate-pulse',
          icon: Wifi,
        };
    }
  })();

  const riderCopy = (() => {
    if (status === 'DELIVERED') {
      return {
        title: 'Delivered',
        subtitle: 'Your order has arrived. Enjoy your meal!',
        tone: 'text-herb-700 bg-herb-50 border-herb-100',
      };
    }
    if (!rider) {
      if (tracking.dispatchStatus === 'SEARCHING' || tracking.dispatchStatus === 'OFFERED') {
        return {
          title: 'Finding a nearby delivery partner',
          subtitle: 'We’ll update this screen as soon as a partner accepts your order.',
          tone: 'text-amber-900 bg-saffron-50 border-saffron-100',
        };
      }
      return {
        title: 'No delivery partner assigned yet',
        subtitle:
          status === 'PLACED' || status === 'ACCEPTED'
            ? 'A partner will be matched once your meal is ready for pickup.'
            : 'Preparing delivery assignment.',
        tone: 'text-ink-700 bg-cream-50 border-ink-200',
      };
    }
    if (!rider.online || rider.location?.stale) {
      return {
        title: 'Delivery partner assigned · Location paused',
        subtitle: rider.location?.timestamp
          ? `Last shared location at ${formatDateTime(rider.location.timestamp)}.`
          : 'Waiting for a fresh location update from your delivery partner.',
        tone: 'text-amber-900 bg-saffron-50 border-saffron-100',
      };
    }
    return {
      title: 'Delivery partner assigned · Live',
      subtitle: rider.location?.timestamp
        ? `Location updated at ${formatDateTime(rider.location.timestamp)}.`
        : 'Connected and heading toward pickup or drop-off.',
      tone: 'text-herb-700 bg-herb-50 border-herb-100',
    };
  })();

  return (
    <section className="mt-6 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-8">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="font-display text-xl font-bold text-ink-950">Live delivery updates</h2>
          <p className="mt-0.5 text-xs text-ink-500">
            Route progress and approximate arrival window for your order.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs font-semibold ${badge.classes}`}
          >
            <span className={`h-2 w-2 rounded-full ${badge.dot}`} />
            {badge.text}
          </span>
          {(tracking.connectionState === 'error' || tracking.connectionState === 'degraded') && (
            <Button
              size="sm"
              variant="outline"
              leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
              onClick={onReconnect}
            >
              Reconnect
            </Button>
          )}
        </div>
      </div>

      {/* Notices */}
      {tracking.connectionState === 'error' && tracking.errorMessage && (
        <StatusBanner tone="error" title="Live updates unavailable" className="mt-4">
          {tracking.errorMessage}
        </StatusBanner>
      )}
      {tracking.degraded && tracking.connectionState !== 'error' && (
        <StatusBanner tone="warning" title="Showing periodic updates" className="mt-4">
          Live updates are briefly delayed. We’re checking your latest order status every few
          seconds automatically.
        </StatusBanner>
      )}
      {tracking.replayGap && !tracking.degraded && (
        <StatusBanner tone="info" className="mt-4">
          You’re back in sync with the latest order status after a brief interruption.
        </StatusBanner>
      )}

      {/* ETA + Route Progress Visual */}
      <div className="mt-6 grid gap-5 md:grid-cols-12">
        {/* ETA card */}
        <div className="flex flex-col justify-between rounded-2xl border border-ink-200/80 bg-cream-50/80 p-5 md:col-span-4">
          <div className="flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-ink-400">
            <Clock className="h-3.5 w-3.5 text-tomato-500" />
            Estimated arrival
          </div>

          <div className="mt-3">
            {status === 'DELIVERED' ? (
              <>
                <p className="font-display text-3xl font-extrabold text-herb-700">Arrived</p>
                <p className="mt-1 text-xs text-ink-500">Order delivered to your address.</p>
              </>
            ) : tracking.eta ? (
              <>
                <p className="font-display text-3xl font-extrabold text-ink-950">
                  ~{tracking.eta.minutes} min
                </p>
                <p className="mt-1 text-xs text-ink-500">
                  Approximate estimate — does not include live road traffic.
                </p>
              </>
            ) : (
              <>
                <p className="font-display text-xl font-bold text-ink-700">Estimate unavailable</p>
                <p className="mt-1 text-xs text-ink-500">
                  {hasDeliveryCoords
                    ? 'Waiting for updated kitchen or partner timing.'
                    : 'Delivery coordinates were not attached to this order.'}
                </p>
              </>
            )}
          </div>
        </div>

        {/* Route progress visual (no fake road map) */}
        <div className="flex flex-col justify-between rounded-2xl border border-ink-200/80 bg-white p-5 md:col-span-8">
          <div className="flex items-center justify-between gap-2 text-xs font-semibold text-ink-500">
            <span className="inline-flex items-center gap-1.5 text-ink-900">
              <Store className="h-4 w-4 text-tomato-500" />
              Kitchen
            </span>
            <span className="inline-flex items-center gap-1.5 text-ink-900">
              <Home className="h-4 w-4 text-herb-600" />
              Your address
            </span>
          </div>

          <div className="relative my-7 px-3">
            <div className="h-2.5 w-full overflow-hidden rounded-full bg-cream-200">
              <div
                className="h-full rounded-full bg-gradient-to-r from-tomato-500 to-herb-600 transition-all duration-700 ease-out"
                style={{ width: `${progressPct}%` }}
              />
            </div>

            {/* Kitchen pin */}
            <span
              className="absolute -top-2.5 left-0 flex h-7 w-7 items-center justify-center rounded-full border-2 border-white bg-tomato-500 text-white shadow-sm"
              aria-hidden="true"
            >
              <Store className="h-3.5 w-3.5" />
            </span>

            {/* Moving rider marker */}
            <span
              className={`absolute -top-3.5 flex h-9 w-9 -translate-x-1/2 items-center justify-center rounded-full border-2 border-white shadow-md transition-all duration-700 ease-out ${
                status === 'DELIVERED'
                  ? 'bg-herb-600 text-white'
                  : rider && !rider.online
                    ? 'bg-amber-500 text-white'
                    : 'bg-ink-950 text-white'
              }`}
              style={{ left: `${progressPct}%` }}
              aria-label="Order route progress marker"
            >
              {status === 'DELIVERED' ? (
                <CheckCircle2 className="h-4 w-4" />
              ) : (
                <Bike className="h-4 w-4" />
              )}
            </span>

            {/* Destination pin */}
            <span
              className={`absolute -top-2.5 right-0 flex h-7 w-7 items-center justify-center rounded-full border-2 border-white shadow-sm ${
                status === 'DELIVERED'
                  ? 'bg-herb-600 text-white'
                  : 'bg-cream-200 text-ink-600'
              }`}
              aria-hidden="true"
            >
              <Home className="h-3.5 w-3.5" />
            </span>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-500">
            <span className="inline-flex items-center gap-1.5">
              <Navigation className="h-3.5 w-3.5 text-ink-400" />
              {hasLocation && rider?.location
                ? `Latest coordinates: ${rider.location.lat.toFixed(4)}, ${rider.location.lng.toFixed(4)}`
                : 'Live road map view isn’t enabled yet — progress reflects real order updates.'}
            </span>
            <span>{progressPct}% along route</span>
          </div>
        </div>
      </div>

      {/* Rider status pill */}
      <div className={`mt-5 flex items-start gap-3 rounded-2xl border p-4 ${riderCopy.tone}`}>
        <span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-white/80">
          <Bike className="h-4 w-4" />
        </span>
        <div>
          <p className="text-sm font-bold">{riderCopy.title}</p>
          <p className="mt-0.5 text-xs leading-relaxed opacity-90">{riderCopy.subtitle}</p>
        </div>
      </div>
    </section>
  );
}
