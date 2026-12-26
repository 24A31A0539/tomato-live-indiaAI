import { ArrowRight, Bike, LayoutDashboard, ShieldAlert, Store, UtensilsCrossed } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { formatRoleLabel, getRoleHomePath } from '../lib/format';
import type { RoleName } from '../types/api';

interface RoleWorkspacePageProps {
  role: Exclude<RoleName, 'CUSTOMER'>;
}

const WORKSPACE_DETAILS: Record<
  Exclude<RoleName, 'CUSTOMER'>,
  {
    title: string;
    subtitle: string;
    icon: typeof Store;
    capabilities: string[];
  }
> = {
  RESTAURANT: {
    title: 'Restaurant Partner Hub',
    subtitle: 'Manage your kitchen storefront, live menu, and incoming orders.',
    icon: Store,
    capabilities: [
      'Update restaurant details, opening status, and contact info',
      'Add, edit, and pause menu items and pricing',
      'Review new orders and mark meals ready for pickup',
    ],
  },
  RIDER: {
    title: 'Delivery Partner Hub',
    subtitle: 'Go online, accept nearby delivery requests, and complete drop-offs.',
    icon: Bike,
    capabilities: [
      'Toggle online availability and share live location',
      'Review and accept nearby delivery offers',
      'Mark orders picked up and delivered',
    ],
  },
  ADMIN: {
    title: 'Operations Admin Hub',
    subtitle: 'Review partner applications and oversee Tomato Live operations.',
    icon: LayoutDashboard,
    capabilities: [
      'Approve or request changes on restaurant applications',
      'Approve or request changes on delivery partner applications',
      'Monitor platform accounts and active deliveries',
    ],
  },
};

export function RoleWorkspacePage({ role }: RoleWorkspacePageProps) {
  const { user, isAuthenticated, isRestoring, setActiveRole } = useAuth();
  const details = WORKSPACE_DETAILS[role];
  const Icon = details.icon;

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-4xl px-4 py-14 sm:px-6">
        <div className="h-56 animate-pulse rounded-3xl bg-cream-200/70" />
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
          <Icon className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">{details.title}</h1>
        <p className="mt-2 text-sm text-ink-500">
          Sign in with an approved {formatRoleLabel(role).toLowerCase()} account to access this
          workspace.
        </p>
        <Link to="/login" className="mt-6 inline-block">
          <Button rightIcon={<ArrowRight className="h-4 w-4" />}>Log in</Button>
        </Link>
      </div>
    );
  }

  const hasAccess = user.roles.includes(role);

  if (!hasAccess) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-saffron-50 text-saffron-500">
          <ShieldAlert className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Access restricted</h1>
        <p className="mt-2 text-sm text-ink-500">
          Your account doesn’t currently have {formatRoleLabel(role)} access.
        </p>
        <div className="mt-6 flex flex-wrap justify-center gap-3">
          {role === 'RESTAURANT' && (
            <Link to="/partner/restaurant">
              <Button>Apply as a restaurant</Button>
            </Link>
          )}
          {role === 'RIDER' && (
            <Link to="/partner/rider">
              <Button>Apply as a delivery partner</Button>
            </Link>
          )}
          <Link to="/">
            <Button variant="outline">Back to browsing</Button>
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-4xl px-4 py-12 sm:px-6 lg:px-8">
      <div className="rounded-3xl bg-ink-950 p-7 text-white shadow-[var(--shadow-card)] sm:p-10">
        <span className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-tomato-300">
          <Icon className="h-3.5 w-3.5" />
          {formatRoleLabel(role)}
        </span>
        <h1 className="mt-4 font-display text-3xl font-extrabold tracking-tight sm:text-4xl">
          {details.title}
        </h1>
        <p className="mt-3 max-w-2xl text-sm leading-relaxed text-white/75 sm:text-base">
          {details.subtitle}
        </p>
      </div>

      <StatusBanner tone="info" title="Workspace arriving next" className="mt-6">
        Your <strong>{formatRoleLabel(role)}</strong> access is verified and active. The full
        management workspace is scheduled right after the customer ordering experience so every
        screen launches complete and connected.
      </StatusBanner>

      <div className="mt-6 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-8">
        <h2 className="font-display text-lg font-bold text-ink-950">What will live here</h2>
        <ul className="mt-4 space-y-3 text-sm text-ink-700">
          {details.capabilities.map((cap) => (
            <li key={cap} className="flex items-start gap-2.5">
              <span className="mt-1.5 h-2 w-2 shrink-0 rounded-full bg-tomato-500" />
              <span>{cap}</span>
            </li>
          ))}
        </ul>

        <div className="mt-7 flex flex-wrap gap-3 border-t border-cream-100 pt-6">
          {user.roles.includes('CUSTOMER') && (
            <Link to={getRoleHomePath('CUSTOMER')} onClick={() => setActiveRole('CUSTOMER')}>
              <Button variant="outline" leftIcon={<UtensilsCrossed className="h-4 w-4" />}>
                Switch to customer browsing
              </Button>
            </Link>
          )}
          <Link to="/profile">
            <Button variant="secondary">View my account</Button>
          </Link>
        </div>
      </div>
    </div>
  );
}
