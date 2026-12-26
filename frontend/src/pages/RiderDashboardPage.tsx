import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowRight,
  Bike,
  Clock,
  Gauge,
  Package,
  RefreshCw,
  ShieldAlert,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { getRiderProfile, listRiderOrders } from '../api/rider';
import { RiderDeliveriesSection } from '../components/rider/RiderDeliveriesSection';
import { RiderLocationPanel } from '../components/rider/RiderLocationPanel';
import { RiderOffersSection } from '../components/rider/RiderOffersSection';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { ApiClientError } from '../lib/apiClient';
import { formatAccountStatus, formatDateTime, formatVehicleLabel } from '../lib/format';

export function RiderDashboardPage() {
  const { user, isAuthenticated, isRestoring } = useAuth();
  const queryClient = useQueryClient();

  const riderId = user?.riderId ?? null;
  const hasRiderAccess = Boolean(isAuthenticated && user?.roles.includes('RIDER') && riderId);

  const profileQuery = useQuery({
    queryKey: ['rider', 'profile', riderId],
    queryFn: ({ signal }) => getRiderProfile(riderId!, signal),
    enabled: hasRiderAccess,
    refetchInterval: 10_000,
    retry: (failureCount, err) => {
      if (err instanceof ApiClientError && (err.status === 401 || err.status === 403 || err.status === 404)) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const readyCountQuery = useQuery({
    queryKey: ['rider', 'orders', riderId, 'READY'],
    queryFn: ({ signal }) => listRiderOrders(riderId!, { status: 'READY', page: 0, size: 20 }, signal),
    enabled: hasRiderAccess && Boolean(profileQuery.data),
    refetchInterval: 10_000,
  });

  const pickedUpCountQuery = useQuery({
    queryKey: ['rider', 'orders', riderId, 'PICKED_UP'],
    queryFn: ({ signal }) =>
      listRiderOrders(riderId!, { status: 'PICKED_UP', page: 0, size: 20 }, signal),
    enabled: hasRiderAccess && Boolean(profileQuery.data),
    refetchInterval: 10_000,
  });

  const handleManualRefresh = () => {
    void queryClient.invalidateQueries({ queryKey: ['rider'] });
  };

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-7xl px-4 py-14 sm:px-6 lg:px-8">
        <div className="h-44 animate-pulse rounded-3xl bg-cream-200/70" />
        <div className="mt-6 grid gap-4 sm:grid-cols-4">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="h-28 animate-pulse rounded-2xl bg-cream-200/60" />
          ))}
        </div>
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
          <Bike className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Delivery Partner Hub</h1>
        <p className="mt-2 text-sm text-ink-500">
          Sign in with your approved delivery partner account to go online, respond to offers, and
          complete deliveries.
        </p>
        <Link to="/login" className="mt-6 inline-block">
          <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Log in</Button>
        </Link>
      </div>
    );
  }

  if (!user.roles.includes('RIDER')) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-saffron-50 text-saffron-500">
          <ShieldAlert className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Access restricted</h1>
        <p className="mt-2 text-sm text-ink-500">
          Your account doesn&apos;t currently have Delivery Partner access.
        </p>
        <div className="mt-6 flex flex-wrap justify-center gap-3">
          <Link to="/partner/rider">
            <Button>Apply as a delivery partner</Button>
          </Link>
          <Link to="/">
            <Button variant="outline">Back to browsing</Button>
          </Link>
        </div>
      </div>
    );
  }

  if (!riderId) {
    return (
      <div className="mx-auto max-w-xl px-4 py-16 sm:px-6">
        <StatusBanner tone="warning" title="No rider profile linked">
          Your account has the delivery partner role, but no rider profile ID is attached yet.
        </StatusBanner>
        <div className="mt-6">
          <Link to="/partner/rider">
            <Button variant="outline">Review delivery application</Button>
          </Link>
        </div>
      </div>
    );
  }

  if (profileQuery.isLoading) {
    return (
      <div className="mx-auto max-w-7xl px-4 py-12 sm:px-6 lg:px-8">
        <div className="h-44 animate-pulse rounded-3xl bg-cream-200/70" />
        <div className="mt-6 grid gap-4 sm:grid-cols-4">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="h-28 animate-pulse rounded-2xl bg-cream-200/60" />
          ))}
        </div>
      </div>
    );
  }

  if (profileQuery.isError || !profileQuery.data) {
    const err = profileQuery.error;
    return (
      <div className="mx-auto max-w-xl px-4 py-16 sm:px-6">
        <StatusBanner tone="error" title="Unable to load rider workspace">
          {err instanceof ApiClientError
            ? err.message
            : 'Please check your connection and try again.'}
        </StatusBanner>
        <div className="mt-6 flex gap-3">
          <Button
            leftIcon={<RefreshCw className="h-4 w-4" />}
            onClick={() => void profileQuery.refetch()}
          >
            Try again
          </Button>
          <Link to="/">
            <Button variant="outline">Back to browsing</Button>
          </Link>
        </div>
      </div>
    );
  }

  const profile = profileQuery.data;
  const activeDeliveryCount =
    (readyCountQuery.data?.totalElements ?? 0) + (pickedUpCountQuery.data?.totalElements ?? 0);

  return (
    <div className="mx-auto max-w-7xl space-y-6 px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      {/* Header */}
      <div className="flex flex-col gap-5 rounded-3xl bg-ink-950 p-6 text-white shadow-[var(--shadow-card)] lg:flex-row lg:items-end lg:justify-between lg:p-8">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
              <Bike className="h-3.5 w-3.5" />
              Delivery Partner Hub
            </span>
            <span className="inline-flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-white/85">
              Account: {formatAccountStatus(user.status)}
            </span>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold ${
                profile.online
                  ? 'bg-emerald-500/20 text-emerald-200'
                  : 'bg-white/10 text-white/75'
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  profile.online ? 'bg-emerald-400' : 'bg-white/40'
                }`}
              />
              {profile.online ? 'Online' : 'Offline'}
            </span>
          </div>

          <h1 className="mt-3 font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
            {user.fullName}
          </h1>
          <p className="mt-1.5 text-sm text-white/75">
            {formatVehicleLabel(profile.vehicleType)}
            {profile.vehicleNumber ? ` · ${profile.vehicleNumber}` : ''}
          </p>
        </div>

        <Button
          size="sm"
          variant="outline"
          className="self-start border-white/20 bg-white/10 text-white hover:bg-white/20 hover:text-white lg:self-auto"
          isLoading={profileQuery.isFetching}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={handleManualRefresh}
        >
          Refresh all
        </Button>
      </div>

      {/* Section A: Rider Overview KPI cards (real backend fields only) */}
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <div className="rounded-2xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)]">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Availability
            </span>
            <span
              className={`flex h-9 w-9 items-center justify-center rounded-xl ${
                profile.online ? 'bg-herb-50 text-herb-700' : 'bg-cream-100 text-ink-600'
              }`}
            >
              {profile.online ? <Wifi className="h-4 w-4" /> : <WifiOff className="h-4 w-4" />}
            </span>
          </div>
          <p className="mt-3 font-display text-2xl font-extrabold text-ink-950">
            {profile.online ? 'Online' : 'Offline'}
          </p>
          <p className="mt-1 text-xs text-ink-500">
            {profile.online ? 'Eligible for nearby dispatch' : 'GPS heartbeat paused'}
          </p>
        </div>

        <div className="rounded-2xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)]">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Capacity
            </span>
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-tomato-50 text-tomato-600">
              <Gauge className="h-4 w-4" />
            </span>
          </div>
          <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink-950">
            {profile.activeCapacity} / {profile.maxCapacity}
          </p>
          <p className="mt-1 text-xs text-ink-500">
            Active · {profile.reservedCapacity} reserved for offers
          </p>
        </div>

        <div className="rounded-2xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)]">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Active deliveries
            </span>
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-saffron-50 text-amber-700">
              <Package className="h-4 w-4" />
            </span>
          </div>
          <p className="mt-3 font-display text-2xl font-extrabold tabular-nums text-ink-950">
            {readyCountQuery.isLoading || pickedUpCountQuery.isLoading ? '—' : activeDeliveryCount}
          </p>
          <p className="mt-1 text-xs text-ink-500">Ready &amp; picked up orders</p>
        </div>

        <div className="rounded-2xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)]">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
              Last location update
            </span>
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-cream-100 text-ink-700">
              <Clock className="h-4 w-4" />
            </span>
          </div>
          <p className="mt-3 font-display text-base font-extrabold text-ink-950">
            {profile.lastLocationAt ? formatDateTime(profile.lastLocationAt) : 'Not shared yet'}
          </p>
          <p className="mt-1 font-mono text-[11px] text-ink-500">
            {profile.lastLatitude !== null && profile.lastLongitude !== null
              ? `${profile.lastLatitude.toFixed(4)}, ${profile.lastLongitude.toFixed(4)}`
              : 'No coordinates recorded'}
          </p>
        </div>
      </div>

      {/* Location & Availability controls */}
      <RiderLocationPanel riderId={riderId} profile={profile} />

      {/* Incoming Offers */}
      <RiderOffersSection
        riderId={riderId}
        profile={profile}
        onOfferResolved={handleManualRefresh}
      />

      {/* Assigned Active Deliveries & History */}
      <RiderDeliveriesSection riderId={riderId} />
    </div>
  );
}
