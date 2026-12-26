import {
  ArrowRight,
  Bike,
  Heart,
  HelpCircle,
  LayoutDashboard,
  LogOut,
  MapPin,
  Package,
  ShieldCheck,
  Store,
  User,
} from 'lucide-react';
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate } from 'react-router-dom';
import { listMyOrders } from '../api/orders';
import {
  listMyRestaurantApplications,
  listMyRiderApplications,
} from '../api/partners';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import {
  formatAccountStatus,
  formatApplicationStatus,
  formatMoney,
  formatOrderStatus,
  formatPaymentStatus,
  formatRoleLabel,
  formatShortDate,
  formatVehicleLabel,
  getInitials,
  getRoleHomePath,
} from '../lib/format';

type ProfileSection =
  | 'personal'
  | 'security'
  | 'addresses'
  | 'orders'
  | 'favourites'
  | 'support'
  | 'restaurant'
  | 'rider';

const NAV_ITEMS: { id: ProfileSection; label: string; icon: typeof User }[] = [
  { id: 'personal', label: 'Personal information', icon: User },
  { id: 'security', label: 'Email & security', icon: ShieldCheck },
  { id: 'addresses', label: 'Saved addresses', icon: MapPin },
  { id: 'orders', label: 'My orders', icon: Package },
  { id: 'favourites', label: 'Favourites', icon: Heart },
  { id: 'support', label: 'Help & support', icon: HelpCircle },
  { id: 'restaurant', label: 'Restaurant partner', icon: Store },
  { id: 'rider', label: 'Delivery partner', icon: Bike },
];

export function ProfilePage() {
  const { user, activeRole, isAuthenticated, isRestoring, setActiveRole, logout } = useAuth();
  const { notify } = useToast();
  const navigate = useNavigate();
  const [section, setSection] = useState<ProfileSection>('personal');

  const restaurantApps = useQuery({
    queryKey: ['my-restaurant-applications'],
    queryFn: ({ signal }) => listMyRestaurantApplications(signal),
    enabled: isAuthenticated,
  });

  const riderApps = useQuery({
    queryKey: ['my-rider-applications'],
    queryFn: ({ signal }) => listMyRiderApplications(signal),
    enabled: isAuthenticated,
  });

  const isCustomer = Boolean(isAuthenticated && user?.roles.includes('CUSTOMER'));
  const myOrders = useQuery({
    queryKey: ['my-orders', 0, 5],
    queryFn: ({ signal }) => listMyOrders(0, 5, signal),
    enabled: isCustomer,
  });

  if (isRestoring) {
    return (
      <div className="mx-auto max-w-5xl px-4 py-14 sm:px-6">
        <div className="h-64 animate-pulse rounded-3xl bg-cream-200/70" />
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
          <User className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">Sign in to your account</h1>
        <p className="mt-2 text-sm text-ink-500">
          View your details, email verification status, and partner applications in one place.
        </p>
        <div className="mt-6 flex justify-center gap-3">
          <Link to="/login">
            <Button variant="outline">Log in</Button>
          </Link>
          <Link to="/signup">
            <Button>Create account</Button>
          </Link>
        </div>
      </div>
    );
  }

  const handleSignOut = () => {
    logout();
    notify('info', 'Signed out', 'See you again soon.');
    navigate('/');
  };

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6 lg:px-8">
      {/* Header banner */}
      <div className="flex flex-col gap-5 rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:flex-row sm:items-center sm:justify-between sm:p-8">
        <div className="flex items-center gap-4">
          <span className="flex h-16 w-16 shrink-0 items-center justify-center rounded-2xl bg-tomato-500 font-display text-2xl font-extrabold text-white shadow-sm">
            {getInitials(user.fullName)}
          </span>
          <div>
            <h1 className="font-display text-2xl font-extrabold text-ink-950">{user.fullName}</h1>
            <p className="text-sm text-ink-500">{user.email}</p>
            <div className="mt-2 flex flex-wrap gap-1.5">
              {user.roles.map((role) => (
                <button
                  key={role}
                  type="button"
                  onClick={() => {
                    setActiveRole(role);
                    navigate(getRoleHomePath(role));
                  }}
                  className={`cursor-pointer rounded-full px-2.5 py-0.5 text-[11px] font-semibold transition ${
                    role === activeRole
                      ? 'bg-tomato-500 text-white'
                      : 'bg-cream-100 text-ink-700 hover:bg-cream-200'
                  }`}
                >
                  {formatRoleLabel(role)}
                </button>
              ))}
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          {user.roles.includes('ADMIN') && (
            <Link to="/workspace/admin" onClick={() => setActiveRole('ADMIN')}>
              <Button size="sm" leftIcon={<LayoutDashboard className="h-4 w-4" />}>
                Admin Dashboard
              </Button>
            </Link>
          )}
          <Button
            variant="outline"
            size="sm"
            onClick={handleSignOut}
            leftIcon={<LogOut className="h-4 w-4" />}
          >
            Sign out
          </Button>
        </div>
      </div>

      {/* Main layout */}
      <div className="mt-8 grid gap-6 lg:grid-cols-12">
        <aside className="lg:col-span-4 xl:col-span-3">
          <nav
            aria-label="Account sections"
            className="flex flex-row gap-1.5 overflow-x-auto rounded-2xl border border-ink-200/80 bg-white p-2 shadow-[var(--shadow-soft)] lg:flex-col"
          >
            {NAV_ITEMS.map((item) => {
              const Icon = item.icon;
              const active = section === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSection(item.id)}
                  className={`flex shrink-0 cursor-pointer items-center gap-2.5 rounded-xl px-3.5 py-2.5 text-left text-sm font-semibold transition ${
                    active
                      ? 'bg-tomato-50 text-tomato-700'
                      : 'text-ink-700 hover:bg-cream-100 hover:text-ink-950'
                  }`}
                >
                  <Icon className="h-4 w-4 shrink-0" />
                  <span>{item.label}</span>
                </button>
              );
            })}
            <button
              type="button"
              onClick={handleSignOut}
              className="hidden cursor-pointer items-center gap-2.5 rounded-xl border-t border-cream-100 px-3.5 py-2.5 text-left text-sm font-semibold text-ink-600 transition hover:bg-cream-100 hover:text-tomato-600 lg:mt-1 lg:flex"
            >
              <LogOut className="h-4 w-4 shrink-0" />
              <span>Sign out</span>
            </button>
          </nav>
        </aside>

        <section className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-8 lg:col-span-8 xl:col-span-9">
          {section === 'personal' && (
            <div className="space-y-5">
              <div>
                <h2 className="font-display text-xl font-bold text-ink-950">Personal information</h2>
                <p className="mt-1 text-sm text-ink-500">Your current Tomato Live profile details.</p>
              </div>
              <dl className="grid gap-4 sm:grid-cols-2">
                <div className="rounded-2xl bg-cream-50 p-4">
                  <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Full name
                  </dt>
                  <dd className="mt-1 text-sm font-bold text-ink-950">{user.fullName}</dd>
                </div>
                <div className="rounded-2xl bg-cream-50 p-4">
                  <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Email address
                  </dt>
                  <dd className="mt-1 text-sm font-bold text-ink-950">{user.email}</dd>
                </div>
                <div className="rounded-2xl bg-cream-50 p-4">
                  <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Phone number
                  </dt>
                  <dd className="mt-1 text-sm font-bold text-ink-950">
                    {user.phone || 'Not provided'}
                  </dd>
                </div>
                <div className="rounded-2xl bg-cream-50 p-4">
                  <dt className="text-xs font-semibold uppercase tracking-wider text-ink-400">
                    Account status
                  </dt>
                  <dd className="mt-1 text-sm font-bold text-ink-950">
                    {formatAccountStatus(user.status)}
                  </dd>
                </div>
              </dl>
              <StatusBanner tone="info">
                Editing your name or phone number directly from this page isn’t available yet.
              </StatusBanner>
            </div>
          )}

          {section === 'security' && (
            <div className="space-y-5">
              <div>
                <h2 className="font-display text-xl font-bold text-ink-950">
                  Email verification &amp; security
                </h2>
                <p className="mt-1 text-sm text-ink-500">
                  Keep your account verified so you’re ready for ordering and partner access.
                </p>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-ink-200/80 p-5">
                <div>
                  <p className="text-sm font-bold text-ink-950">Email address</p>
                  <p className="mt-0.5 text-sm text-ink-500">{user.email}</p>
                </div>
                {user.emailVerified ? (
                  <span className="rounded-full bg-herb-50 px-3 py-1 text-xs font-bold text-herb-700">
                    Verified
                  </span>
                ) : (
                  <Link to="/verify-email">
                    <Button size="sm">Verify now</Button>
                  </Link>
                )}
              </div>
              <StatusBanner tone="info">
                Password changes and forgot-password recovery aren’t available in the app yet.
              </StatusBanner>
            </div>
          )}

          {section === 'addresses' && (
            <div className="space-y-4">
              <h2 className="font-display text-xl font-bold text-ink-950">Saved addresses</h2>
              <StatusBanner tone="info" title="Coming soon">
                Account-synced delivery addresses aren’t available yet. For now, you can set a
                temporary delivery address using the location selector in the top bar.
              </StatusBanner>
            </div>
          )}

          {section === 'orders' && (
            <div className="space-y-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <h2 className="font-display text-xl font-bold text-ink-950">My orders</h2>
                  <p className="mt-1 text-sm text-ink-500">
                    {isCustomer && myOrders.data
                      ? `${myOrders.data.totalElements} ${myOrders.data.totalElements === 1 ? 'order' : 'orders'} in your history`
                      : 'View your orders and payment status.'}
                  </p>
                </div>
                {isCustomer && (
                  <Link to="/orders">
                    <Button size="sm" rightIcon={<ArrowRight className="h-4 w-4" />}>
                      View all orders
                    </Button>
                  </Link>
                )}
              </div>

              {!isCustomer ? (
                <StatusBanner tone="info">
                  Order history is available for customer accounts.
                </StatusBanner>
              ) : myOrders.isLoading ? (
                <div className="h-24 animate-pulse rounded-2xl bg-cream-100" />
              ) : myOrders.isError ? (
                <StatusBanner tone="error">
                  Could not load your recent orders right now.
                </StatusBanner>
              ) : (myOrders.data?.content.length ?? 0) === 0 ? (
                <div className="space-y-4">
                  <StatusBanner tone="info">
                    You haven’t placed any orders yet. Explore local kitchens to start your first
                    order.
                  </StatusBanner>
                  <Link to="/#restaurants" className="inline-block">
                    <Button variant="outline" size="sm" rightIcon={<ArrowRight className="h-4 w-4" />}>
                      Browse restaurants
                    </Button>
                  </Link>
                </div>
              ) : (
                <div className="space-y-3">
                  {myOrders.data?.content.map((order) => (
                    <Link
                      key={order.id}
                      to={`/orders/${order.id}`}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-ink-200/80 p-4 transition hover:border-tomato-200 hover:bg-cream-50/60"
                    >
                      <div>
                        <p className="text-sm font-bold text-ink-950">
                          {formatOrderStatus(order.status)} ·{' '}
                          {formatMoney(order.totalAmount, order.currency)}
                        </p>
                        <p className="text-xs text-ink-500">
                          {formatShortDate(order.createdAt)} ·{' '}
                          {order.items.map((i) => `${i.quantity}× ${i.itemName}`).join(', ')}
                        </p>
                      </div>
                      <span
                        className={`rounded-full px-3 py-1 text-xs font-bold ${
                          order.paymentStatus === 'PAID'
                            ? 'bg-herb-50 text-herb-700'
                            : order.paymentStatus === 'FAILED'
                              ? 'bg-tomato-50 text-tomato-700'
                              : 'bg-saffron-50 text-amber-900'
                        }`}
                      >
                        {formatPaymentStatus(order.paymentStatus)}
                      </span>
                    </Link>
                  ))}
                </div>
              )}
            </div>
          )}

          {section === 'favourites' && (
            <div className="space-y-4">
              <h2 className="font-display text-xl font-bold text-ink-950">Favourites</h2>
              <StatusBanner tone="info" title="Coming soon">
                Saving favourite restaurants and dishes isn’t supported yet. We’ll turn it on once
                account favourites are ready.
              </StatusBanner>
            </div>
          )}

          {section === 'support' && (
            <div className="space-y-4">
              <h2 className="font-display text-xl font-bold text-ink-950">Help &amp; support</h2>
              <StatusBanner tone="info" title="Launching alongside ordering">
                Interactive order support will be available here once ordering goes live so we can
                help directly with your active deliveries.
              </StatusBanner>
            </div>
          )}

          {section === 'restaurant' && (
            <div className="space-y-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <h2 className="font-display text-xl font-bold text-ink-950">
                    Restaurant partner application
                  </h2>
                  <p className="mt-1 text-sm text-ink-500">
                    Apply to list your kitchen on Tomato Live or check your current review status.
                  </p>
                </div>
                <Link to="/partner/restaurant">
                  <Button size="sm" rightIcon={<ArrowRight className="h-4 w-4" />}>
                    Open application
                  </Button>
                </Link>
              </div>

              {restaurantApps.isLoading ? (
                <div className="h-24 animate-pulse rounded-2xl bg-cream-100" />
              ) : (restaurantApps.data ?? []).length === 0 ? (
                <StatusBanner tone="info">
                  You haven’t submitted a restaurant application yet.
                </StatusBanner>
              ) : (
                <div className="space-y-3">
                  {restaurantApps.data?.map((app) => (
                    <div
                      key={app.id}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-ink-200/80 p-4"
                    >
                      <div>
                        <p className="text-sm font-bold text-ink-950">{app.restaurantName}</p>
                        <p className="text-xs text-ink-500">
                          Submitted {formatShortDate(app.createdAt)} · {app.addressLine}
                        </p>
                      </div>
                      <span className="rounded-full bg-cream-100 px-3 py-1 text-xs font-bold text-ink-800">
                        {formatApplicationStatus(app.status)}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {section === 'rider' && (
            <div className="space-y-5">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <h2 className="font-display text-xl font-bold text-ink-950">
                    Delivery partner application
                  </h2>
                  <p className="mt-1 text-sm text-ink-500">
                    Deliver with Tomato Live or track your application status here.
                  </p>
                </div>
                <Link to="/partner/rider">
                  <Button size="sm" rightIcon={<ArrowRight className="h-4 w-4" />}>
                    Open application
                  </Button>
                </Link>
              </div>

              {riderApps.isLoading ? (
                <div className="h-24 animate-pulse rounded-2xl bg-cream-100" />
              ) : (riderApps.data ?? []).length === 0 ? (
                <StatusBanner tone="info">
                  You haven’t submitted a delivery partner application yet.
                </StatusBanner>
              ) : (
                <div className="space-y-3">
                  {riderApps.data?.map((app) => (
                    <div
                      key={app.id}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-ink-200/80 p-4"
                    >
                      <div>
                        <p className="text-sm font-bold text-ink-950">
                          {formatVehicleLabel(app.vehicleType)}
                        </p>
                        <p className="text-xs text-ink-500">
                          Submitted {formatShortDate(app.createdAt)}
                        </p>
                      </div>
                      <span className="rounded-full bg-cream-100 px-3 py-1 text-xs font-bold text-ink-800">
                        {formatApplicationStatus(app.status)}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
