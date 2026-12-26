import {
  ArrowRight,
  Bike,
  ChevronDown,
  LayoutDashboard,
  LogOut,
  MapPin,
  Menu,
  Package,
  ShieldCheck,
  ShoppingBag,
  Store,
  User,
  UtensilsCrossed,
  X,
} from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useCart } from '../context/CartContext';
import { useToast } from '../context/ToastContext';
import { formatRoleLabel, getInitials, getRoleHomePath } from '../lib/format';
import type { RoleName, SavedLocation } from '../types/api';
import { BrandLogo } from './BrandLogo';
import { Button } from './ui/Button';

interface NavbarProps {
  currentLocation: SavedLocation | null;
  onOpenLocationModal: () => void;
}

function RoleIcon({ role, className }: { role: RoleName; className?: string }) {
  if (role === 'RESTAURANT') return <Store className={className} />;
  if (role === 'RIDER') return <Bike className={className} />;
  if (role === 'ADMIN') return <LayoutDashboard className={className} />;
  return <UtensilsCrossed className={className} />;
}

export function Navbar({ currentLocation, onOpenLocationModal }: NavbarProps) {
  const { user, activeRole, isAuthenticated, setActiveRole, logout } = useAuth();
  const { itemCount, openDrawer } = useCart();
  const { notify } = useToast();
  const navigate = useNavigate();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleClick = (event: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(event.target as Node)) {
        setMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClick);
    return () => document.removeEventListener('mousedown', handleClick);
  }, []);

  const handleLogout = () => {
    logout();
    setMenuOpen(false);
    setMobileOpen(false);
    notify('info', 'Signed out', 'See you again soon.');
    navigate('/');
  };

  const handleSwitchRole = (role: RoleName) => {
    setActiveRole(role);
    setMenuOpen(false);
    setMobileOpen(false);
    navigate(getRoleHomePath(role));
    notify('info', `Switched to ${formatRoleLabel(role)}`);
  };

  const locationTitle = currentLocation
    ? currentLocation.formattedShort
    : 'Set delivery location';

  const hasMultiRole = Boolean(user && user.roles.length > 1);

  return (
    <header className="sticky top-0 z-40 border-b border-ink-200/70 bg-white/92 backdrop-blur-md">
      <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-4 px-4 sm:px-6 lg:px-8">
        <div className="flex min-w-0 items-center gap-4 lg:gap-6">
          <BrandLogo />

          <button
            type="button"
            onClick={onOpenLocationModal}
            className="hidden cursor-pointer items-center gap-2 rounded-full border border-ink-200/90 bg-cream-50 px-3.5 py-1.5 text-left transition hover:border-tomato-200 hover:bg-tomato-50/40 md:inline-flex"
          >
            <MapPin className="h-4 w-4 shrink-0 text-tomato-500" />
            <span className="max-w-[200px] truncate text-sm font-medium text-ink-900">
              {locationTitle}
            </span>
            <ChevronDown className="h-3.5 w-3.5 text-ink-400" />
          </button>
        </div>

        <nav className="hidden items-center gap-1.5 md:flex" aria-label="Main navigation">
          <Link
            to="/#restaurants"
            className="rounded-xl px-3 py-2 text-sm font-medium text-ink-700 transition hover:bg-cream-100 hover:text-ink-950"
          >
            Restaurants
          </Link>
          <Link
            to="/partner"
            className="rounded-xl px-3 py-2 text-sm font-medium text-ink-700 transition hover:bg-cream-100 hover:text-ink-950"
          >
            Partner with us
          </Link>

          <button
            type="button"
            onClick={openDrawer}
            aria-label={`Open cart (${itemCount} items)`}
            className="relative inline-flex cursor-pointer items-center gap-2 rounded-xl border border-ink-200 bg-white px-3 py-2 text-sm font-semibold text-ink-900 transition hover:border-tomato-200 hover:bg-tomato-50/40"
          >
            <ShoppingBag className="h-4 w-4 text-tomato-500" />
            <span>Cart</span>
            {itemCount > 0 && (
              <span className="inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-tomato-500 px-1.5 text-[11px] font-bold text-white">
                {itemCount}
              </span>
            )}
          </button>

          {isAuthenticated && user?.roles.includes('ADMIN') && (
            <Link
              to="/workspace/admin"
              onClick={() => setActiveRole('ADMIN')}
              className="inline-flex items-center gap-1.5 rounded-xl bg-tomato-50 px-3 py-2 text-sm font-semibold text-tomato-700 transition hover:bg-tomato-100"
            >
              <LayoutDashboard className="h-4 w-4" />
              Admin Dashboard
            </Link>
          )}

          {isAuthenticated && activeRole !== 'CUSTOMER' && activeRole !== 'ADMIN' && (
            <Link
              to={getRoleHomePath(activeRole)}
              className="inline-flex items-center gap-1.5 rounded-xl bg-tomato-50 px-3 py-2 text-sm font-semibold text-tomato-700 transition hover:bg-tomato-100"
            >
              <RoleIcon role={activeRole} className="h-4 w-4" />
              {formatRoleLabel(activeRole)} Hub
            </Link>
          )}

          {!isAuthenticated ? (
            <div className="ml-2 flex items-center gap-2">
              <Link to="/login">
                <Button variant="ghost" size="sm">
                  Log in
                </Button>
              </Link>
              <Link to="/signup">
                <Button size="sm">Sign up</Button>
              </Link>
            </div>
          ) : (
            <div className="relative ml-1" ref={menuRef}>
              <button
                type="button"
                onClick={() => setMenuOpen((prev) => !prev)}
                className="inline-flex cursor-pointer items-center gap-2.5 rounded-full border border-ink-200 bg-white py-1 pl-1 pr-3 text-sm font-semibold text-ink-900 transition hover:border-tomato-200 hover:bg-cream-50"
                aria-expanded={menuOpen}
                aria-haspopup="menu"
              >
                <span className="flex h-8 w-8 items-center justify-center rounded-full bg-tomato-500 text-xs font-bold text-white">
                  {getInitials(user?.fullName ?? 'U')}
                </span>
                <span className="max-w-[125px] truncate">{user?.fullName}</span>
                <ChevronDown className="h-4 w-4 text-ink-400" />
              </button>

              {menuOpen && (
                <div
                  role="menu"
                  className="animate-fade-up absolute right-0 mt-2 w-76 overflow-hidden rounded-2xl border border-ink-200 bg-white shadow-[var(--shadow-float)]"
                >
                  <div className="border-b border-cream-100 bg-cream-50/80 px-4 py-3.5">
                    <p className="truncate text-sm font-bold text-ink-950">{user?.fullName}</p>
                    <p className="truncate text-xs text-ink-500">{user?.email}</p>
                    <div className="mt-2 inline-flex items-center gap-1.5 rounded-full bg-white px-2.5 py-0.5 text-[11px] font-semibold text-ink-700 ring-1 ring-ink-200">
                      <RoleIcon role={activeRole} className="h-3 w-3 text-tomato-500" />
                      Active: {formatRoleLabel(activeRole)}
                    </div>
                  </div>

                  {hasMultiRole && user && (
                    <div className="border-b border-cream-100 p-2">
                      <p className="px-2.5 pb-1.5 pt-1 text-[10px] font-bold uppercase tracking-wider text-ink-400">
                        Switch view
                      </p>
                      <div className="space-y-1">
                        {user.roles.map((role) => {
                          const isCurrent = role === activeRole;
                          return (
                            <button
                              key={role}
                              type="button"
                              onClick={() => handleSwitchRole(role)}
                              className={`flex w-full cursor-pointer items-center justify-between rounded-xl px-2.5 py-2 text-xs font-semibold transition ${
                                isCurrent
                                  ? 'bg-tomato-50 text-tomato-700'
                                  : 'text-ink-700 hover:bg-cream-100'
                              }`}
                            >
                              <span className="flex items-center gap-2">
                                <RoleIcon role={role} className="h-3.5 w-3.5" />
                                {formatRoleLabel(role)}
                              </span>
                              {isCurrent ? (
                                <span className="text-[10px] font-bold uppercase">Active</span>
                              ) : (
                                <ArrowRight className="h-3 w-3 opacity-60" />
                              )}
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  )}

                  <div className="p-2">
                    <Link
                      to="/profile"
                      onClick={() => setMenuOpen(false)}
                      className="flex items-center gap-2.5 rounded-xl px-3 py-2.5 text-sm font-medium text-ink-800 transition hover:bg-cream-100"
                    >
                      <User className="h-4 w-4 text-ink-500" />
                      My account &amp; profile
                    </Link>

                    {user?.roles.includes('ADMIN') && (
                      <Link
                        to="/workspace/admin"
                        onClick={() => {
                          setActiveRole('ADMIN');
                          setMenuOpen(false);
                        }}
                        className="mt-0.5 flex items-center gap-2.5 rounded-xl bg-tomato-50/70 px-3 py-2.5 text-sm font-semibold text-tomato-700 transition hover:bg-tomato-100"
                      >
                        <LayoutDashboard className="h-4 w-4 text-tomato-600" />
                        Admin Dashboard
                      </Link>
                    )}

                    {user?.roles.includes('CUSTOMER') && (
                      <Link
                        to="/orders"
                        onClick={() => setMenuOpen(false)}
                        className="mt-0.5 flex items-center gap-2.5 rounded-xl px-3 py-2 text-sm font-medium text-ink-700 transition hover:bg-cream-100"
                      >
                        <Package className="h-4 w-4 text-ink-500" />
                        My orders
                      </Link>
                    )}

                    {user && !user.emailVerified && (
                      <Link
                        to="/verify-email"
                        onClick={() => setMenuOpen(false)}
                        className="mt-0.5 flex items-center gap-2.5 rounded-xl bg-saffron-50 px-3 py-2.5 text-sm font-semibold text-amber-900 transition hover:bg-saffron-100"
                      >
                        <ShieldCheck className="h-4 w-4 text-saffron-500" />
                        Verify your email
                      </Link>
                    )}

                    <Link
                      to="/partner/restaurant"
                      onClick={() => setMenuOpen(false)}
                      className="mt-0.5 flex items-center gap-2.5 rounded-xl px-3 py-2 text-sm font-medium text-ink-700 transition hover:bg-cream-100"
                    >
                      <Store className="h-4 w-4 text-ink-500" />
                      Restaurant partner
                    </Link>

                    <Link
                      to="/partner/rider"
                      onClick={() => setMenuOpen(false)}
                      className="mt-0.5 flex items-center gap-2.5 rounded-xl px-3 py-2 text-sm font-medium text-ink-700 transition hover:bg-cream-100"
                    >
                      <Bike className="h-4 w-4 text-ink-500" />
                      Delivery partner
                    </Link>

                    <button
                      type="button"
                      role="menuitem"
                      onClick={handleLogout}
                      className="mt-1 flex w-full cursor-pointer items-center gap-2.5 rounded-xl border-t border-cream-100 px-3 py-2.5 text-sm font-medium text-ink-700 transition hover:bg-cream-100 hover:text-tomato-600"
                    >
                      <LogOut className="h-4 w-4" />
                      Sign out
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </nav>

        <div className="flex items-center gap-2 md:hidden">
          <button
            type="button"
            onClick={openDrawer}
            aria-label={`Open cart (${itemCount} items)`}
            className="relative inline-flex h-10 w-10 items-center justify-center rounded-xl border border-ink-200 bg-white text-ink-800"
          >
            <ShoppingBag className="h-4 w-4 text-tomato-500" />
            {itemCount > 0 && (
              <span className="absolute -right-1 -top-1 inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-tomato-500 px-1 text-[10px] font-bold text-white">
                {itemCount}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => setMobileOpen((prev) => !prev)}
            aria-label={mobileOpen ? 'Close navigation menu' : 'Open navigation menu'}
            className="inline-flex h-10 w-10 items-center justify-center rounded-xl border border-ink-200 text-ink-700"
          >
            {mobileOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>
        </div>
      </div>

      {mobileOpen && (
        <div className="animate-fade-in border-t border-cream-200 bg-white px-4 pb-5 pt-4 md:hidden">
          <button
            type="button"
            onClick={() => {
              setMobileOpen(false);
              onOpenLocationModal();
            }}
            className="mb-3 flex w-full items-center gap-2.5 rounded-xl border border-ink-200 bg-cream-50 px-3.5 py-2.5 text-sm font-medium text-ink-900"
          >
            <MapPin className="h-4 w-4 text-tomato-500" />
            <span className="truncate">{locationTitle}</span>
            <ChevronDown className="ml-auto h-4 w-4 text-ink-400" />
          </button>

          <div className="space-y-1">
            <Link
              to="/#restaurants"
              onClick={() => setMobileOpen(false)}
              className="block rounded-xl px-3 py-2.5 text-sm font-semibold text-ink-900 hover:bg-cream-100"
            >
              Browse restaurants
            </Link>
            <Link
              to="/partner"
              onClick={() => setMobileOpen(false)}
              className="block rounded-xl px-3 py-2.5 text-sm font-semibold text-ink-900 hover:bg-cream-100"
            >
              Partner with Tomato Live
            </Link>
          </div>

          {!isAuthenticated ? (
            <div className="mt-4 grid grid-cols-2 gap-2">
              <Link to="/login" onClick={() => setMobileOpen(false)}>
                <Button variant="outline" className="w-full">
                  Log in
                </Button>
              </Link>
              <Link to="/signup" onClick={() => setMobileOpen(false)}>
                <Button className="w-full">Sign up</Button>
              </Link>
            </div>
          ) : (
            <div className="mt-4 space-y-2.5 rounded-2xl border border-ink-200 bg-cream-50/70 p-3.5">
              <div className="flex items-center gap-2.5">
                <span className="flex h-9 w-9 items-center justify-center rounded-full bg-tomato-500 text-xs font-bold text-white">
                  {getInitials(user?.fullName ?? 'U')}
                </span>
                <div className="min-w-0">
                  <p className="truncate text-sm font-bold text-ink-950">{user?.fullName}</p>
                  <p className="truncate text-xs text-ink-500">{user?.email}</p>
                </div>
              </div>

              {hasMultiRole && user && (
                <div className="flex flex-wrap gap-1.5 pt-1">
                  {user.roles.map((role) => (
                    <button
                      key={role}
                      type="button"
                      onClick={() => handleSwitchRole(role)}
                      className={`rounded-full px-3 py-1 text-xs font-semibold ${
                        role === activeRole
                          ? 'bg-tomato-500 text-white'
                          : 'bg-white text-ink-700 ring-1 ring-ink-200'
                      }`}
                    >
                      {formatRoleLabel(role)}
                    </button>
                  ))}
                </div>
              )}

              <Link
                to="/profile"
                onClick={() => setMobileOpen(false)}
                className="block rounded-xl bg-white px-3 py-2 text-center text-xs font-semibold text-ink-900 ring-1 ring-ink-200"
              >
                My account &amp; profile
              </Link>

              {user?.roles.includes('ADMIN') && (
                <Link
                  to="/workspace/admin"
                  onClick={() => {
                    setActiveRole('ADMIN');
                    setMobileOpen(false);
                  }}
                  className="block rounded-xl bg-tomato-50 px-3 py-2 text-center text-xs font-semibold text-tomato-700 ring-1 ring-tomato-200"
                >
                  Admin Dashboard
                </Link>
              )}

              {user?.roles.includes('CUSTOMER') && (
                <Link
                  to="/orders"
                  onClick={() => setMobileOpen(false)}
                  className="block rounded-xl bg-white px-3 py-2 text-center text-xs font-semibold text-ink-900 ring-1 ring-ink-200"
                >
                  My orders
                </Link>
              )}

              {user && !user.emailVerified && (
                <Link
                  to="/verify-email"
                  onClick={() => setMobileOpen(false)}
                  className="block rounded-xl bg-saffron-100 px-3 py-2 text-center text-xs font-semibold text-amber-900"
                >
                  Verify your email
                </Link>
              )}

              <Button variant="outline" size="sm" className="w-full" onClick={handleLogout}>
                Sign out
              </Button>
            </div>
          )}
        </div>
      )}
    </header>
  );
}
