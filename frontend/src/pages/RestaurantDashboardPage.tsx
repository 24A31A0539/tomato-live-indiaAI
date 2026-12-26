import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowRight,
  ClipboardList,
  RefreshCw,
  ShieldAlert,
  Store,
  UtensilsCrossed,
} from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import {
  getOwnerRestaurantProfile,
  listOwnerMenuItems,
  listRestaurantOrders,
  updateOwnerRestaurantOpen,
} from '../api/restaurantOwner';
import { RestaurantMenuTab } from '../components/restaurant/RestaurantMenuTab';
import { RestaurantOrdersTab } from '../components/restaurant/RestaurantOrdersTab';
import { RestaurantProfileTab } from '../components/restaurant/RestaurantProfileTab';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';

type DashboardTab = 'ORDERS' | 'MENU' | 'PROFILE';

const ORDER_POLL_MS = 10_000;

export function RestaurantDashboardPage() {
  const { user, isAuthenticated, isRestoring } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [tab, setTab] = useState<DashboardTab>('ORDERS');
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [refreshTick, setRefreshTick] = useState(0);

  const isRestaurantOwner = Boolean(isAuthenticated && user?.roles.includes('RESTAURANT'));
  const refetchInterval = isRestaurantOwner && autoRefresh ? ORDER_POLL_MS : false;

  const profileQuery = useQuery({
    queryKey: ['restaurant', 'profile'],
    queryFn: ({ signal }) => getOwnerRestaurantProfile(signal),
    enabled: isRestaurantOwner,
    retry: (failureCount, err) => {
      if (err instanceof ApiClientError && (err.status === 401 || err.status === 403 || err.status === 404)) {
        return false;
      }
      return failureCount < 1;
    },
  });

  const hasProfile = Boolean(profileQuery.data);

  // Badge counts for tab header
  const placedBadgeQuery = useQuery({
    queryKey: ['restaurant', 'order-counts', 'PLACED'],
    queryFn: ({ signal }) => listRestaurantOrders({ status: 'PLACED', page: 0, size: 1 }, signal),
    enabled: isRestaurantOwner && hasProfile,
    refetchInterval,
  });

  const menuBadgeQuery = useQuery({
    queryKey: ['restaurant', 'menu'],
    queryFn: ({ signal }) => listOwnerMenuItems(signal),
    enabled: isRestaurantOwner && hasProfile,
  });

  const toggleOpenMutation = useMutation({
    mutationFn: (open: boolean) => updateOwnerRestaurantOpen({ open }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['restaurant', 'profile'], updated);
      notify(
        updated.open ? 'success' : 'info',
        updated.open ? 'Store is now open' : 'Store is now closed',
        updated.open
          ? 'Your restaurant is visible and accepting new orders.'
          : 'Customers cannot place new orders while closed.'
      );
    },
    onError: (err) => {
      notify(
        'error',
        'Could not update store status',
        err instanceof ApiClientError ? err.message : 'Please try again.'
      );
    },
  });

  const handleManualRefresh = () => {
    setRefreshTick((t) => t + 1);
    void queryClient.invalidateQueries({ queryKey: ['restaurant'] });
  };

  // --- Guards ---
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
          <Store className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">
          Restaurant Partner Hub
        </h1>
        <p className="mt-2 text-sm text-ink-500">
          Sign in with your approved restaurant partner account to manage orders, menu items, and
          store details.
        </p>
        <Link to="/login" className="mt-6 inline-block">
          <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Log in</Button>
        </Link>
      </div>
    );
  }

  if (!user.roles.includes('RESTAURANT')) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-saffron-50 text-saffron-500">
          <ShieldAlert className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Access restricted</h1>
        <p className="mt-2 text-sm text-ink-500">
          Your account doesn&apos;t currently have Restaurant Partner access.
        </p>
        <div className="mt-6 flex flex-wrap justify-center gap-3">
          <Link to="/partner/restaurant">
            <Button>Apply as a restaurant</Button>
          </Link>
          <Link to="/">
            <Button variant="outline">Back to browsing</Button>
          </Link>
        </div>
      </div>
    );
  }

  if (profileQuery.isLoading) {
    return (
      <div className="mx-auto max-w-7xl px-4 py-12 sm:px-6 lg:px-8">
        <div className="h-44 animate-pulse rounded-3xl bg-cream-200/70" />
        <div className="mt-6 h-12 w-72 animate-pulse rounded-2xl bg-cream-200/60" />
        <div className="mt-6 h-72 animate-pulse rounded-3xl bg-cream-200/60" />
      </div>
    );
  }

  if (profileQuery.isError || !profileQuery.data) {
    const err = profileQuery.error;
    const isMissingProfile = err instanceof ApiClientError && err.status === 404;

    return (
      <div className="mx-auto max-w-xl px-4 py-16 sm:px-6">
        <StatusBanner
          tone={isMissingProfile ? 'warning' : 'error'}
          title={
            isMissingProfile
              ? 'No restaurant profile linked'
              : 'Unable to load your restaurant workspace'
          }
        >
          {err instanceof ApiClientError
            ? err.message
            : 'Please check your connection and try again.'}
        </StatusBanner>
        <div className="mt-6 flex flex-wrap gap-3">
          {!isMissingProfile && (
            <Button
              leftIcon={<RefreshCw className="h-4 w-4" />}
              onClick={() => void profileQuery.refetch()}
            >
              Try again
            </Button>
          )}
          {isMissingProfile && (
            <Link to="/partner/restaurant">
              <Button>Review restaurant application</Button>
            </Link>
          )}
          <Link to="/">
            <Button variant="outline">Back to browsing</Button>
          </Link>
        </div>
      </div>
    );
  }

  const profile = profileQuery.data;
  const placedCount = placedBadgeQuery.data?.totalElements ?? 0;
  const menuCount = menuBadgeQuery.data?.length;

  return (
    <div className="mx-auto max-w-7xl px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      {/* Hero header */}
      <div className="flex flex-col gap-5 rounded-3xl bg-ink-950 p-6 text-white shadow-[var(--shadow-card)] lg:flex-row lg:items-end lg:justify-between lg:p-8">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
              <Store className="h-3.5 w-3.5" />
              Restaurant Partner Hub
            </span>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold ${
                profile.open
                  ? 'bg-emerald-500/20 text-emerald-200'
                  : 'bg-white/10 text-white/75'
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  profile.open ? 'bg-emerald-400' : 'bg-white/40'
                }`}
              />
              {profile.open ? 'Open for orders' : 'Closed'}
            </span>
          </div>

          <h1 className="mt-3 truncate font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
            {profile.restaurantName}
          </h1>
          <p className="mt-1.5 line-clamp-1 text-sm text-white/70">{profile.addressLine}</p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <Button
            size="sm"
            variant={profile.open ? 'outline' : 'primary'}
            className={
              profile.open
                ? 'border-white/25 bg-white/10 text-white hover:bg-white/20 hover:text-white'
                : ''
            }
            isLoading={toggleOpenMutation.isPending}
            onClick={() => toggleOpenMutation.mutate(!profile.open)}
          >
            {profile.open ? 'Mark closed' : 'Mark open'}
          </Button>

          <button
            type="button"
            onClick={() => setAutoRefresh((prev) => !prev)}
            className={`inline-flex h-9 cursor-pointer items-center gap-2 rounded-xl border px-3.5 text-xs font-semibold transition ${
              autoRefresh
                ? 'border-emerald-400/40 bg-emerald-500/15 text-emerald-200'
                : 'border-white/15 bg-white/5 text-white/70 hover:bg-white/10'
            }`}
          >
            <span
              className={`h-2 w-2 rounded-full ${
                autoRefresh ? 'animate-pulse bg-emerald-400' : 'bg-white/40'
              }`}
            />
            {autoRefresh ? 'Auto-refresh 10s' : 'Paused'}
          </button>

          <Button
            size="sm"
            variant="outline"
            className="border-white/20 bg-white/10 text-white hover:bg-white/20 hover:text-white"
            isLoading={profileQuery.isFetching || placedBadgeQuery.isFetching}
            onClick={handleManualRefresh}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            Refresh
          </Button>
        </div>
      </div>

      {/* Primary section tabs */}
      <div className="mt-6 flex flex-wrap items-center gap-2 border-b border-cream-200 pb-4">
        {(
          [
            {
              id: 'ORDERS',
              label: 'Orders',
              icon: ClipboardList,
              badge: placedCount > 0 ? placedCount : undefined,
              badgeTone: 'bg-tomato-500 text-white',
            },
            {
              id: 'MENU',
              label: 'Menu',
              icon: UtensilsCrossed,
              badge: menuCount,
              badgeTone: 'bg-cream-200 text-ink-800',
            },
            {
              id: 'PROFILE',
              label: 'Store profile',
              icon: Store,
              badge: undefined,
              badgeTone: '',
            },
          ] as const
        ).map((item) => {
          const Icon = item.icon;
          const active = tab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => setTab(item.id)}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-2xl px-4 py-2.5 text-sm font-semibold transition ${
                active
                  ? 'bg-ink-950 text-white shadow-sm'
                  : 'bg-white text-ink-700 border border-ink-200/80 hover:border-ink-400'
              }`}
            >
              <Icon className="h-4 w-4" />
              <span>{item.label}</span>
              {item.badge !== undefined && (
                <span
                  className={`rounded-full px-2 py-0.5 text-[11px] font-bold tabular-nums ${
                    active && item.id !== 'ORDERS' ? 'bg-white/20 text-white' : item.badgeTone
                  }`}
                >
                  {item.badge}
                </span>
              )}
            </button>
          );
        })}
      </div>

      {/* Active tab content */}
      <div className="mt-6">
        {tab === 'ORDERS' && (
          <RestaurantOrdersTab
            isEnabled={isRestaurantOwner && hasProfile}
            refetchInterval={refetchInterval}
            refreshTick={refreshTick}
            onSyncTrigger={() => {
              void queryClient.invalidateQueries({ queryKey: ['restaurant', 'order-counts'] });
            }}
          />
        )}

        {tab === 'MENU' && (
          <RestaurantMenuTab isEnabled={isRestaurantOwner && hasProfile} refreshTick={refreshTick} />
        )}

        {tab === 'PROFILE' && <RestaurantProfileTab profile={profile} />}
      </div>
    </div>
  );
}
