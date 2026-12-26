import {
  ArrowRight,
  Bike,
  Calendar,
  CheckCircle2,
  Clock,
  Eye,
  FileText,
  LayoutDashboard,
  Mail,
  MapPin,
  Phone,
  RefreshCw,
  ShieldAlert,
  Store,
  User,
  X,
  XCircle,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import {
  approveRestaurantApplication,
  approveRiderApplication,
  listAdminRestaurantApplications,
  listAdminRiderApplications,
  rejectRestaurantApplication,
  rejectRiderApplication,
} from '../api/admin';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import {
  formatApplicationStatus,
  formatShortDate,
  formatVehicleLabel,
} from '../lib/format';
import type {
  AdminRestaurantApplicationResponse,
  AdminRiderApplicationResponse,
  ApplicationStatus,
} from '../types/api';

type SectionTab = 'RESTAURANT' | 'RIDER';
type SelectedApp =
  | { kind: 'RESTAURANT'; data: AdminRestaurantApplicationResponse }
  | { kind: 'RIDER'; data: AdminRiderApplicationResponse };

type ConfirmAction =
  | { kind: 'RESTAURANT' | 'RIDER'; action: 'APPROVE' | 'REJECT'; id: string; title: string };

const AUTO_REFRESH_MS = 12_000;
const PAGE_SIZE = 20;

const STATUS_BADGE: Record<ApplicationStatus, string> = {
  PENDING_APPROVAL: 'bg-saffron-50 text-amber-900 border-saffron-100',
  APPROVED: 'bg-herb-50 text-herb-700 border-herb-100',
  REJECTED: 'bg-tomato-50 text-tomato-700 border-tomato-200',
};

function shortId(id: string): string {
  return id.length > 13 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  try {
    return new Intl.DateTimeFormat('en-IN', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    }).format(new Date(iso));
  } catch {
    return formatShortDate(iso);
  }
}

export function AdminDashboardPage() {
  const { user, isAuthenticated, isRestoring } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [tab, setTab] = useState<SectionTab>('RESTAURANT');
  const [statusFilter, setStatusFilter] = useState<ApplicationStatus>('PENDING_APPROVAL');
  const [page, setPage] = useState(0);
  const [autoRefresh, setAutoRefresh] = useState(true);

  const [selected, setSelected] = useState<SelectedApp | null>(null);
  const [confirmAction, setConfirmAction] = useState<ConfirmAction | null>(null);
  const [rejectionReason, setRejectionReason] = useState('');
  const [rejectionError, setRejectionError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const isAdmin = Boolean(isAuthenticated && user?.roles.includes('ADMIN'));
  const refetchInterval = isAdmin && autoRefresh ? AUTO_REFRESH_MS : false;

  // Lightweight KPI count queries (size=1 to retrieve exact backend totalElements)
  const pendingRestCount = useQuery({
    queryKey: ['admin', 'counts', 'restaurants', 'PENDING_APPROVAL'],
    queryFn: ({ signal }) =>
      listAdminRestaurantApplications({ status: 'PENDING_APPROVAL', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });
  const approvedRestCount = useQuery({
    queryKey: ['admin', 'counts', 'restaurants', 'APPROVED'],
    queryFn: ({ signal }) =>
      listAdminRestaurantApplications({ status: 'APPROVED', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });
  const rejectedRestCount = useQuery({
    queryKey: ['admin', 'counts', 'restaurants', 'REJECTED'],
    queryFn: ({ signal }) =>
      listAdminRestaurantApplications({ status: 'REJECTED', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });

  const pendingRiderCount = useQuery({
    queryKey: ['admin', 'counts', 'riders', 'PENDING_APPROVAL'],
    queryFn: ({ signal }) =>
      listAdminRiderApplications({ status: 'PENDING_APPROVAL', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });
  const approvedRiderCount = useQuery({
    queryKey: ['admin', 'counts', 'riders', 'APPROVED'],
    queryFn: ({ signal }) =>
      listAdminRiderApplications({ status: 'APPROVED', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });
  const rejectedRiderCount = useQuery({
    queryKey: ['admin', 'counts', 'riders', 'REJECTED'],
    queryFn: ({ signal }) =>
      listAdminRiderApplications({ status: 'REJECTED', page: 0, size: 1 }, signal),
    enabled: isAdmin,
    refetchInterval,
  });

  // Active table queries
  const restListQuery = useQuery({
    queryKey: ['admin', 'restaurants', statusFilter, page],
    queryFn: ({ signal }) =>
      listAdminRestaurantApplications({ status: statusFilter, page, size: PAGE_SIZE }, signal),
    enabled: isAdmin && tab === 'RESTAURANT',
    refetchInterval: tab === 'RESTAURANT' ? refetchInterval : false,
  });

  const riderListQuery = useQuery({
    queryKey: ['admin', 'riders', statusFilter, page],
    queryFn: ({ signal }) =>
      listAdminRiderApplications({ status: statusFilter, page, size: PAGE_SIZE }, signal),
    enabled: isAdmin && tab === 'RIDER',
    refetchInterval: tab === 'RIDER' ? refetchInterval : false,
  });

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin'] });
  };

  const approveRestMutation = useMutation({
    mutationFn: (id: string) => approveRestaurantApplication(id),
    onSuccess: (res) => {
      invalidateAll();
      setConfirmAction(null);
      setSelected({ kind: 'RESTAURANT', data: res.application });
      setActionError(null);
      notify(
        'success',
        'Restaurant approved',
        `${res.application.restaurantName} is now an approved restaurant partner.`
      );
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError ? err.message : 'Unable to approve this application.';
      setActionError(msg);
      notify('error', 'Approval failed', msg);
    },
  });

  const rejectRestMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      rejectRestaurantApplication(id, { rejectionReason: reason }),
    onSuccess: (res) => {
      invalidateAll();
      setConfirmAction(null);
      setRejectionReason('');
      setSelected({ kind: 'RESTAURANT', data: res });
      setActionError(null);
      notify('info', 'Application rejected', `Feedback recorded for ${res.restaurantName}.`);
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError ? err.message : 'Unable to reject this application.';
      setActionError(msg);
      notify('error', 'Rejection failed', msg);
    },
  });

  const approveRiderMutation = useMutation({
    mutationFn: (id: string) => approveRiderApplication(id),
    onSuccess: (res) => {
      invalidateAll();
      setConfirmAction(null);
      setSelected({ kind: 'RIDER', data: res.application });
      setActionError(null);
      notify(
        'success',
        'Delivery partner approved',
        `${formatVehicleLabel(res.application.vehicleType)} rider access is now active.`
      );
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError ? err.message : 'Unable to approve this application.';
      setActionError(msg);
      notify('error', 'Approval failed', msg);
    },
  });

  const rejectRiderMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      rejectRiderApplication(id, { rejectionReason: reason }),
    onSuccess: (res) => {
      invalidateAll();
      setConfirmAction(null);
      setRejectionReason('');
      setSelected({ kind: 'RIDER', data: res });
      setActionError(null);
      notify('info', 'Application rejected', 'Rejection feedback has been saved.');
    },
    onError: (err) => {
      const msg =
        err instanceof ApiClientError ? err.message : 'Unable to reject this application.';
      setActionError(msg);
      notify('error', 'Rejection failed', msg);
    },
  });

  const isMutating =
    approveRestMutation.isPending ||
    rejectRestMutation.isPending ||
    approveRiderMutation.isPending ||
    rejectRiderMutation.isPending;

  const activeQuery = tab === 'RESTAURANT' ? restListQuery : riderListQuery;

  const lastUpdatedLabel = useMemo(() => {
    const ts = activeQuery.dataUpdatedAt;
    if (!ts) return 'Not refreshed yet';
    return new Intl.DateTimeFormat('en-IN', {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    }).format(new Date(ts));
  }, [activeQuery.dataUpdatedAt]);

  const handleManualRefresh = () => {
    invalidateAll();
  };

  const openConfirm = (
    kind: 'RESTAURANT' | 'RIDER',
    action: 'APPROVE' | 'REJECT',
    id: string,
    title: string
  ) => {
    setActionError(null);
    setRejectionError(null);
    setRejectionReason('');
    setConfirmAction({ kind, action, id, title });
  };

  const handleConfirmSubmit = () => {
    if (!confirmAction || isMutating) return;
    setActionError(null);

    if (confirmAction.action === 'APPROVE') {
      if (confirmAction.kind === 'RESTAURANT') {
        approveRestMutation.mutate(confirmAction.id);
      } else {
        approveRiderMutation.mutate(confirmAction.id);
      }
      return;
    }

    const trimmed = rejectionReason.trim();
    if (!trimmed) {
      setRejectionError('Please provide a clear reason for rejecting this application.');
      return;
    }
    if (trimmed.length > 500) {
      setRejectionError('Rejection reason must be 500 characters or fewer.');
      return;
    }
    setRejectionError(null);

    if (confirmAction.kind === 'RESTAURANT') {
      rejectRestMutation.mutate({ id: confirmAction.id, reason: trimmed });
    } else {
      rejectRiderMutation.mutate({ id: confirmAction.id, reason: trimmed });
    }
  };

  // --- Guards ---
  if (isRestoring) {
    return (
      <div className="mx-auto max-w-6xl px-4 py-14 sm:px-6">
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
          <LayoutDashboard className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Admin sign-in required</h1>
        <p className="mt-2 text-sm text-ink-500">
          Sign in with your administrator account to review restaurant and delivery partner
          applications.
        </p>
        <Link to="/login" className="mt-6 inline-block">
          <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Log in</Button>
        </Link>
      </div>
    );
  }

  if (!user.roles.includes('ADMIN')) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-saffron-50 text-saffron-500">
          <ShieldAlert className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Access restricted</h1>
        <p className="mt-2 text-sm text-ink-500">
          Only authorized Tomato Live administrators can review partner applications.
        </p>
        <Link to="/" className="mt-6 inline-block">
          <Button variant="outline">Back to browsing</Button>
        </Link>
      </div>
    );
  }

  const totalPendingRest = pendingRestCount.data?.totalElements ?? 0;
  const totalPendingRider = pendingRiderCount.data?.totalElements ?? 0;
  const totalApproved =
    (approvedRestCount.data?.totalElements ?? 0) + (approvedRiderCount.data?.totalElements ?? 0);
  const totalRejected =
    (rejectedRestCount.data?.totalElements ?? 0) + (rejectedRiderCount.data?.totalElements ?? 0);

  const countForTabStatus = (s: ApplicationStatus) => {
    if (tab === 'RESTAURANT') {
      if (s === 'PENDING_APPROVAL') return pendingRestCount.data?.totalElements;
      if (s === 'APPROVED') return approvedRestCount.data?.totalElements;
      return rejectedRestCount.data?.totalElements;
    }
    if (s === 'PENDING_APPROVAL') return pendingRiderCount.data?.totalElements;
    if (s === 'APPROVED') return approvedRiderCount.data?.totalElements;
    return rejectedRiderCount.data?.totalElements;
  };

  const kpiCards = [
    {
      label: 'Pending restaurants',
      value: pendingRestCount.isLoading ? '—' : String(totalPendingRest),
      icon: Store,
      tone: 'bg-tomato-50 text-tomato-600',
      onClick: () => {
        setTab('RESTAURANT');
        setStatusFilter('PENDING_APPROVAL');
        setPage(0);
      },
    },
    {
      label: 'Pending riders',
      value: pendingRiderCount.isLoading ? '—' : String(totalPendingRider),
      icon: Bike,
      tone: 'bg-saffron-50 text-amber-700',
      onClick: () => {
        setTab('RIDER');
        setStatusFilter('PENDING_APPROVAL');
        setPage(0);
      },
    },
    {
      label: 'Approved total',
      value:
        approvedRestCount.isLoading || approvedRiderCount.isLoading ? '—' : String(totalApproved),
      icon: CheckCircle2,
      tone: 'bg-herb-50 text-herb-700',
      onClick: () => {
        setStatusFilter('APPROVED');
        setPage(0);
      },
    },
    {
      label: 'Rejected total',
      value:
        rejectedRestCount.isLoading || rejectedRiderCount.isLoading ? '—' : String(totalRejected),
      icon: XCircle,
      tone: 'bg-cream-100 text-ink-700',
      onClick: () => {
        setStatusFilter('REJECTED');
        setPage(0);
      },
    },
  ];

  const isAnyFetching =
    restListQuery.isFetching ||
    riderListQuery.isFetching ||
    pendingRestCount.isFetching ||
    pendingRiderCount.isFetching;

  const restPage = restListQuery.data;
  const riderPage = riderListQuery.data;
  const totalPages = tab === 'RESTAURANT' ? (restPage?.totalPages ?? 0) : (riderPage?.totalPages ?? 0);

  return (
    <div className="mx-auto max-w-7xl px-4 py-8 sm:px-6 lg:px-8 lg:py-10">
      {/* Header */}
      <div className="flex flex-col gap-5 rounded-3xl bg-ink-950 p-6 text-white shadow-[var(--shadow-card)] sm:flex-row sm:items-end sm:justify-between sm:p-8">
        <div>
          <span className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
            <LayoutDashboard className="h-3.5 w-3.5" />
            Operations Console
          </span>
          <h1 className="mt-3 font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
            Partner Approvals
          </h1>
          <p className="mt-1.5 text-sm text-white/70">
            Review incoming restaurant and delivery partner applications in one place.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <button
            type="button"
            onClick={() => setAutoRefresh((prev) => !prev)}
            className={`inline-flex cursor-pointer items-center gap-2 rounded-xl border px-3.5 py-2 text-xs font-semibold transition ${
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
            {autoRefresh ? 'Auto-refresh 12s' : 'Auto-refresh paused'}
          </button>

          <Button
            size="sm"
            variant="outline"
            className="border-white/20 bg-white/10 text-white hover:bg-white/20 hover:text-white"
            isLoading={isAnyFetching}
            onClick={handleManualRefresh}
            leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          >
            Refresh
          </Button>
        </div>
      </div>

      {/* KPI overview cards */}
      <div className="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {kpiCards.map((card) => {
          const Icon = card.icon;
          return (
            <button
              key={card.label}
              type="button"
              onClick={card.onClick}
              className="group cursor-pointer rounded-2xl border border-ink-200/80 bg-white p-5 text-left shadow-[var(--shadow-soft)] transition hover:-translate-y-0.5 hover:border-tomato-200 hover:shadow-[var(--shadow-card)]"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                  {card.label}
                </span>
                <span className={`flex h-9 w-9 items-center justify-center rounded-xl ${card.tone}`}>
                  <Icon className="h-4 w-4" />
                </span>
              </div>
              <p className="mt-3 font-display text-3xl font-extrabold text-ink-950">{card.value}</p>
            </button>
          );
        })}
      </div>

      {/* Section tabs & status filters */}
      <div className="mt-8 overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)]">
        <div className="flex flex-col gap-4 border-b border-cream-200 px-5 py-4 sm:flex-row sm:items-center sm:justify-between sm:px-6">
          <div className="inline-flex rounded-2xl bg-cream-100 p-1">
            <button
              type="button"
              onClick={() => {
                setTab('RESTAURANT');
                setPage(0);
              }}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-xl px-4 py-2 text-sm font-semibold transition ${
                tab === 'RESTAURANT'
                  ? 'bg-white text-ink-950 shadow-sm'
                  : 'text-ink-600 hover:text-ink-900'
              }`}
            >
              <Store className="h-4 w-4" />
              Restaurants
              {totalPendingRest > 0 && (
                <span className="rounded-full bg-tomato-500 px-2 py-0.5 text-[11px] font-bold text-white">
                  {totalPendingRest}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => {
                setTab('RIDER');
                setPage(0);
              }}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-xl px-4 py-2 text-sm font-semibold transition ${
                tab === 'RIDER'
                  ? 'bg-white text-ink-950 shadow-sm'
                  : 'text-ink-600 hover:text-ink-900'
              }`}
            >
              <Bike className="h-4 w-4" />
              Delivery Partners
              {totalPendingRider > 0 && (
                <span className="rounded-full bg-tomato-500 px-2 py-0.5 text-[11px] font-bold text-white">
                  {totalPendingRider}
                </span>
              )}
            </button>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {(
              [
                { value: 'PENDING_APPROVAL', label: 'Pending' },
                { value: 'APPROVED', label: 'Approved' },
                { value: 'REJECTED', label: 'Rejected' },
              ] as const
            ).map((opt) => {
              const count = countForTabStatus(opt.value);
              const active = statusFilter === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  onClick={() => {
                    setStatusFilter(opt.value);
                    setPage(0);
                  }}
                  className={`inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-3.5 py-1.5 text-xs font-semibold transition ${
                    active
                      ? 'border-ink-950 bg-ink-950 text-white'
                      : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
                  }`}
                >
                  <span>{opt.label}</span>
                  {count !== undefined && (
                    <span className={active ? 'text-white/75' : 'text-ink-400'}>({count})</span>
                  )}
                </button>
              );
            })}
          </div>
        </div>

        {/* Last updated bar */}
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-cream-100 bg-cream-50/70 px-5 py-2.5 text-xs text-ink-500 sm:px-6">
          <span className="inline-flex items-center gap-1.5">
            <Clock className="h-3.5 w-3.5" />
            Last updated: {lastUpdatedLabel}
          </span>
          <span>Live review queue with verified applicant contact details</span>
        </div>

        {/* Loading state */}
        {activeQuery.isLoading && (
          <div className="space-y-3 p-6">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="h-20 animate-pulse rounded-2xl bg-cream-100" />
            ))}
          </div>
        )}

        {/* Error state */}
        {activeQuery.isError && !activeQuery.isLoading && (
          <div className="p-10 text-center">
            <p className="font-display text-lg font-bold text-ink-950">
              Could not load applications
            </p>
            <p className="mx-auto mt-1.5 max-w-md text-sm text-ink-500">
              {activeQuery.error instanceof ApiClientError
                ? activeQuery.error.message
                : 'Please check your connection and try again.'}
            </p>
            <Button
              variant="outline"
              size="sm"
              className="mt-4"
              onClick={handleManualRefresh}
              leftIcon={<RefreshCw className="h-4 w-4" />}
            >
              Try again
            </Button>
          </div>
        )}

        {/* Restaurant Applications List */}
        {tab === 'RESTAURANT' && !restListQuery.isLoading && !restListQuery.isError && (
          <>
            {(restPage?.content.length ?? 0) === 0 ? (
              <div className="px-6 py-16 text-center">
                <Store className="mx-auto h-9 w-9 text-ink-300" />
                <h3 className="mt-3 font-display text-lg font-bold text-ink-950">
                  No {formatApplicationStatus(statusFilter).toLowerCase()} restaurant applications
                </h3>
                <p className="mt-1 text-sm text-ink-500">
                  New submissions appear here automatically every 12 seconds.
                </p>
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full min-w-[780px] text-left text-sm">
                  <thead>
                    <tr className="border-b border-cream-200 text-xs font-semibold uppercase tracking-wider text-ink-400">
                      <th className="px-6 py-3.5">Restaurant</th>
                      <th className="px-4 py-3.5">Applicant</th>
                      <th className="px-4 py-3.5">Submitted</th>
                      <th className="px-4 py-3.5">Status</th>
                      <th className="px-6 py-3.5 text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-cream-100">
                    {restPage?.content.map((app) => (
                      <tr key={app.id} className="transition hover:bg-cream-50/70">
                        <td className="px-6 py-4">
                          <p className="font-display font-bold text-ink-950">
                            {app.restaurantName}
                          </p>
                          <p className="mt-0.5 line-clamp-1 max-w-xs text-xs text-ink-500">
                            {app.addressLine}
                          </p>
                        </td>
                        <td className="px-4 py-4">
                          <p className="text-xs font-semibold text-ink-900">{app.applicantName}</p>
                          <p className="mt-0.5 text-xs text-ink-600">{app.applicantEmail}</p>
                          <p className="mt-0.5 text-[11px] text-ink-400">
                            {app.applicantPhone || app.contactPhone || 'No phone provided'}
                          </p>
                        </td>
                        <td className="px-4 py-4 text-xs text-ink-600">
                          {formatShortDate(app.createdAt)}
                        </td>
                        <td className="px-4 py-4">
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${STATUS_BADGE[app.status]}`}
                          >
                            {formatApplicationStatus(app.status)}
                          </span>
                        </td>
                        <td className="px-6 py-4">
                          <div className="flex items-center justify-end gap-2">
                            <Button
                              size="sm"
                              variant="ghost"
                              leftIcon={<Eye className="h-3.5 w-3.5" />}
                              onClick={() => setSelected({ kind: 'RESTAURANT', data: app })}
                            >
                              Details
                            </Button>
                            {app.status === 'PENDING_APPROVAL' && (
                              <>
                                <Button
                                  size="sm"
                                  disabled={isMutating}
                                  onClick={() =>
                                    openConfirm('RESTAURANT', 'APPROVE', app.id, app.restaurantName)
                                  }
                                >
                                  Approve
                                </Button>
                                <Button
                                  size="sm"
                                  variant="danger"
                                  disabled={isMutating}
                                  onClick={() =>
                                    openConfirm('RESTAURANT', 'REJECT', app.id, app.restaurantName)
                                  }
                                >
                                  Reject
                                </Button>
                              </>
                            )}
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}

        {/* Rider Applications List */}
        {tab === 'RIDER' && !riderListQuery.isLoading && !riderListQuery.isError && (
          <>
            {(riderPage?.content.length ?? 0) === 0 ? (
              <div className="px-6 py-16 text-center">
                <Bike className="mx-auto h-9 w-9 text-ink-300" />
                <h3 className="mt-3 font-display text-lg font-bold text-ink-950">
                  No {formatApplicationStatus(statusFilter).toLowerCase()} rider applications
                </h3>
                <p className="mt-1 text-sm text-ink-500">
                  New submissions appear here automatically every 12 seconds.
                </p>
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full min-w-[780px] text-left text-sm">
                  <thead>
                    <tr className="border-b border-cream-200 text-xs font-semibold uppercase tracking-wider text-ink-400">
                      <th className="px-6 py-3.5">Applicant</th>
                      <th className="px-4 py-3.5">Vehicle &amp; Documents</th>
                      <th className="px-4 py-3.5">Submitted</th>
                      <th className="px-4 py-3.5">Status</th>
                      <th className="px-6 py-3.5 text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-cream-100">
                    {riderPage?.content.map((app) => (
                      <tr key={app.id} className="transition hover:bg-cream-50/70">
                        <td className="px-6 py-4">
                          <p className="font-display font-bold text-ink-950">
                            {app.applicantName}
                          </p>
                          <p className="mt-0.5 text-xs text-ink-600">{app.applicantEmail}</p>
                          <p className="mt-0.5 text-[11px] text-ink-400">
                            {app.applicantPhone || 'No phone provided'}
                          </p>
                        </td>
                        <td className="px-4 py-4">
                          <p className="text-xs font-semibold text-ink-900">
                            {formatVehicleLabel(app.vehicleType)}
                            {app.vehicleNumber ? ` · ${app.vehicleNumber}` : ''}
                          </p>
                          <p className="mt-0.5 text-[11px] text-ink-500">
                            License: {app.licenseNumber || 'Not required / omitted'}
                          </p>
                        </td>
                        <td className="px-4 py-4 text-xs text-ink-600">
                          {formatShortDate(app.createdAt)}
                        </td>
                        <td className="px-4 py-4">
                          <span
                            className={`inline-flex rounded-full border px-2.5 py-0.5 text-xs font-semibold ${STATUS_BADGE[app.status]}`}
                          >
                            {formatApplicationStatus(app.status)}
                          </span>
                        </td>
                        <td className="px-6 py-4">
                          <div className="flex items-center justify-end gap-2">
                            <Button
                              size="sm"
                              variant="ghost"
                              leftIcon={<Eye className="h-3.5 w-3.5" />}
                              onClick={() => setSelected({ kind: 'RIDER', data: app })}
                            >
                              Details
                            </Button>
                            {app.status === 'PENDING_APPROVAL' && (
                              <>
                                <Button
                                  size="sm"
                                  disabled={isMutating}
                                  onClick={() =>
                                    openConfirm(
                                      'RIDER',
                                      'APPROVE',
                                      app.id,
                                      `${formatVehicleLabel(app.vehicleType)} rider`
                                    )
                                  }
                                >
                                  Approve
                                </Button>
                                <Button
                                  size="sm"
                                  variant="danger"
                                  disabled={isMutating}
                                  onClick={() =>
                                    openConfirm(
                                      'RIDER',
                                      'REJECT',
                                      app.id,
                                      `${formatVehicleLabel(app.vehicleType)} rider`
                                    )
                                  }
                                >
                                  Reject
                                </Button>
                              </>
                            )}
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}

        {/* Pagination */}
        {totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-cream-200 px-6 py-4">
            <Button
              size="sm"
              variant="outline"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Previous
            </Button>
            <span className="text-xs font-medium text-ink-600">
              Page {page + 1} of {totalPages}
            </span>
            <Button
              size="sm"
              variant="outline"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
            >
              Next
            </Button>
          </div>
        )}
      </div>

      {/* Detail Modal */}
      {selected && (
        <div
          className="animate-fade-in fixed inset-0 z-50 flex items-center justify-center bg-ink-950/50 p-4 backdrop-blur-[2px]"
          role="dialog"
          aria-modal="true"
          onClick={() => setSelected(null)}
        >
          <div
            className="animate-fade-up max-h-[90vh] w-full max-w-xl overflow-y-auto rounded-3xl bg-white p-6 shadow-[var(--shadow-float)] sm:p-8"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-4">
              <div>
                <span
                  className={`inline-flex rounded-full border px-3 py-0.5 text-xs font-bold ${STATUS_BADGE[selected.data.status]}`}
                >
                  {formatApplicationStatus(selected.data.status)}
                </span>
                <h2 className="mt-2.5 font-display text-2xl font-extrabold text-ink-950">
                  {selected.kind === 'RESTAURANT'
                    ? selected.data.restaurantName
                    : `${formatVehicleLabel(selected.data.vehicleType)} Application`}
                </h2>
              </div>
              <button
                type="button"
                onClick={() => setSelected(null)}
                aria-label="Close application details"
                className="rounded-xl p-1.5 text-ink-400 hover:bg-cream-100 hover:text-ink-700"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <dl className="mt-6 grid gap-3.5 text-sm sm:grid-cols-2">
              <div className="rounded-2xl bg-cream-50 p-3.5 sm:col-span-2">
                <dt className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                  <User className="h-3.5 w-3.5" />
                  Applicant details
                </dt>
                <dd className="mt-1.5 text-sm font-bold text-ink-950">
                  {selected.data.applicantName}
                </dd>
                <dd className="mt-1 flex flex-wrap gap-x-5 gap-y-1 text-xs text-ink-600">
                  <span className="inline-flex items-center gap-1.5">
                    <Mail className="h-3.5 w-3.5 text-tomato-500" />
                    {selected.data.applicantEmail}
                  </span>
                  <span className="inline-flex items-center gap-1.5">
                    <Phone className="h-3.5 w-3.5 text-tomato-500" />
                    {selected.data.applicantPhone || 'Not provided'}
                  </span>
                </dd>
                <dd className="mt-1 text-[11px] text-ink-400" title={selected.data.userId}>
                  Account ID: {shortId(selected.data.userId)}
                </dd>
              </div>
              <div className="rounded-2xl bg-cream-50 p-3.5 sm:col-span-2">
                <dt className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                  <Calendar className="h-3.5 w-3.5" />
                  Submitted
                </dt>
                <dd className="mt-1 text-xs font-semibold text-ink-900">
                  {formatDateTime(selected.data.createdAt)}
                </dd>
              </div>

              {selected.kind === 'RESTAURANT' ? (
                <>
                  <div className="rounded-2xl bg-cream-50 p-3.5 sm:col-span-2">
                    <dt className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                      <MapPin className="h-3.5 w-3.5" />
                      Kitchen address
                    </dt>
                    <dd className="mt-1 text-sm text-ink-900">{selected.data.addressLine}</dd>
                    <dd className="mt-1 text-xs text-ink-500">
                      Coordinates: {selected.data.latitude}, {selected.data.longitude}
                    </dd>
                  </div>

                  {selected.data.description && (
                    <div className="rounded-2xl bg-cream-50 p-3.5 sm:col-span-2">
                      <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                        Description
                      </dt>
                      <dd className="mt-1 text-sm text-ink-800">{selected.data.description}</dd>
                    </div>
                  )}

                  <div className="rounded-2xl bg-cream-50 p-3.5">
                    <dt className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                      <Phone className="h-3.5 w-3.5" />
                      Contact phone
                    </dt>
                    <dd className="mt-1 text-sm font-medium text-ink-900">
                      {selected.data.contactPhone || 'Not provided'}
                    </dd>
                  </div>

                  <div className="rounded-2xl bg-cream-50 p-3.5">
                    <dt className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-ink-400">
                      <FileText className="h-3.5 w-3.5" />
                      Business license ref
                    </dt>
                    <dd className="mt-1 text-sm font-medium text-ink-900">
                      {selected.data.businessLicenseRef || 'Not provided'}
                    </dd>
                  </div>
                </>
              ) : (
                <>
                  <div className="rounded-2xl bg-cream-50 p-3.5">
                    <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                      Vehicle number
                    </dt>
                    <dd className="mt-1 text-sm font-semibold text-ink-900">
                      {selected.data.vehicleNumber || 'Not provided'}
                    </dd>
                  </div>
                  <div className="rounded-2xl bg-cream-50 p-3.5">
                    <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                      Driving license
                    </dt>
                    <dd className="mt-1 text-sm font-semibold text-ink-900">
                      {selected.data.licenseNumber || 'Not provided'}
                    </dd>
                  </div>
                </>
              )}

              {selected.data.reviewedAt && (
                <div className="rounded-2xl bg-cream-50 p-3.5 sm:col-span-2">
                  <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Review details
                  </dt>
                  <dd className="mt-1 text-xs text-ink-700">
                    Reviewed {formatDateTime(selected.data.reviewedAt)}
                    {selected.data.reviewedBy ? ` by ${selected.data.reviewedBy}` : ''}
                  </dd>
                </div>
              )}
            </dl>

            {selected.data.status === 'REJECTED' && selected.data.rejectionReason && (
              <StatusBanner tone="error" title="Rejection reason" className="mt-4">
                {selected.data.rejectionReason}
              </StatusBanner>
            )}

            <div className="mt-6 flex flex-wrap justify-end gap-2.5 border-t border-cream-100 pt-5">
              <Button variant="outline" onClick={() => setSelected(null)}>
                Close
              </Button>
              {selected.data.status === 'PENDING_APPROVAL' && (
                <>
                  <Button
                    variant="danger"
                    disabled={isMutating}
                    onClick={() =>
                      openConfirm(
                        selected.kind,
                        'REJECT',
                        selected.data.id,
                        selected.kind === 'RESTAURANT'
                          ? selected.data.restaurantName
                          : `${formatVehicleLabel(selected.data.vehicleType)} rider`
                      )
                    }
                  >
                    Reject
                  </Button>
                  <Button
                    disabled={isMutating}
                    onClick={() =>
                      openConfirm(
                        selected.kind,
                        'APPROVE',
                        selected.data.id,
                        selected.kind === 'RESTAURANT'
                          ? selected.data.restaurantName
                          : `${formatVehicleLabel(selected.data.vehicleType)} rider`
                      )
                    }
                  >
                    Approve application
                  </Button>
                </>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Confirmation Modal */}
      {confirmAction && (
        <div
          className="animate-fade-in fixed inset-0 z-[60] flex items-center justify-center bg-ink-950/60 p-4 backdrop-blur-[2px]"
          role="dialog"
          aria-modal="true"
          onClick={() => !isMutating && setConfirmAction(null)}
        >
          <div
            className="animate-fade-up w-full max-w-md rounded-3xl bg-white p-6 shadow-[var(--shadow-float)] sm:p-7"
            onClick={(e) => e.stopPropagation()}
          >
            <h2 className="font-display text-xl font-extrabold text-ink-950">
              {confirmAction.action === 'APPROVE'
                ? 'Confirm approval'
                : 'Reject application'}
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              {confirmAction.action === 'APPROVE'
                ? `Approve "${confirmAction.title}"? This grants partner access immediately while keeping their existing customer role active.`
                : `Provide clear feedback explaining why "${confirmAction.title}" needs changes before re-applying.`}
            </p>

            {confirmAction.action === 'REJECT' && (
              <div className="mt-4">
                <label
                  htmlFor="rejection-reason"
                  className="mb-1.5 block text-sm font-semibold text-ink-900"
                >
                  Rejection reason
                </label>
                <textarea
                  id="rejection-reason"
                  rows={3}
                  maxLength={500}
                  value={rejectionReason}
                  onChange={(e) => {
                    setRejectionReason(e.target.value);
                    setRejectionError(null);
                  }}
                  placeholder="e.g. Driving license scan is blurry or address details are incomplete."
                  className={`w-full rounded-xl border bg-white px-3.5 py-2.5 text-sm text-ink-950 placeholder:text-ink-400 focus:outline-none focus:ring-2 focus:ring-tomato-500/20 ${
                    rejectionError ? 'border-tomato-500' : 'border-ink-200 focus:border-tomato-500'
                  }`}
                />
                {rejectionError && (
                  <p className="mt-1 text-xs font-medium text-tomato-600" role="alert">
                    {rejectionError}
                  </p>
                )}
              </div>
            )}

            {actionError && (
              <StatusBanner tone="error" className="mt-4">
                {actionError}
              </StatusBanner>
            )}

            <div className="mt-6 flex justify-end gap-2.5">
              <Button
                variant="outline"
                disabled={isMutating}
                onClick={() => setConfirmAction(null)}
              >
                Cancel
              </Button>
              <Button
                variant={confirmAction.action === 'APPROVE' ? 'primary' : 'danger'}
                isLoading={isMutating}
                onClick={handleConfirmSubmit}
              >
                {confirmAction.action === 'APPROVE' ? 'Confirm approval' : 'Confirm rejection'}
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
