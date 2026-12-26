import {
  ArrowLeft,
  ArrowRight,
  MapPin,
  Minus,
  Phone,
  Plus,
  RefreshCw,
  Search,
  ShoppingBag,
  Store,
  UtensilsCrossed,
  X,
} from 'lucide-react';
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { getRestaurant, getRestaurantMenu } from '../api/restaurants';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { VegBadge } from '../components/ui/VegBadge';
import { useAuth } from '../context/AuthContext';
import { MAX_ITEM_QTY, useCart } from '../context/CartContext';
import { useToast } from '../context/ToastContext';
import { ApiClientError } from '../lib/apiClient';
import { formatMoney, getInitials, getSurfaceTone, isSafeImageUrl } from '../lib/format';
import type { MenuItemResponse, RestaurantResponse } from '../types/api';

function MenuItemCard({
  item,
  restaurant,
}: {
  item: MenuItemResponse;
  restaurant: RestaurantResponse | undefined;
}) {
  const { getItemQuantity, addItem, incrementItem, decrementItem } = useCart();
  const { notify } = useToast();
  const [imgFailed, setImgFailed] = useState(false);

  const showImage = isSafeImageUrl(item.imageUrl) && !imgFailed;
  const qty = getItemQuantity(item.id);
  const canOrder = Boolean(restaurant?.open && item.isAvailable);

  const handleAdd = () => {
    if (!restaurant) return;
    const outcome = addItem(restaurant, item);
    if (outcome === 'added') {
      notify('success', 'Added to cart', item.name);
    } else if (outcome === 'blocked') {
      notify(
        'info',
        'Item unavailable',
        !restaurant.open
          ? 'This restaurant is currently closed.'
          : 'This dish is currently unavailable.'
      );
    }
  };

  return (
    <article
      className={`flex gap-4 rounded-2xl border bg-white p-4 transition-all ${
        item.isAvailable
          ? 'border-ink-200/80 shadow-[var(--shadow-soft)] hover:border-tomato-200'
          : 'border-cream-200 bg-cream-50/70 opacity-80'
      }`}
    >
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2">
          <VegBadge isVeg={item.isVeg} />
          {!item.isAvailable && (
            <span className="rounded-full bg-ink-200/70 px-2 py-0.5 text-[11px] font-semibold text-ink-600">
              Sold out
            </span>
          )}
          {item.category && (
            <span className="rounded-full bg-cream-100 px-2 py-0.5 text-[11px] font-medium text-ink-600">
              {item.category}
            </span>
          )}
        </div>

        <h3 className="mt-2 font-display text-base font-bold text-ink-950 sm:text-lg">
          {item.name}
        </h3>

        <p className="mt-1 font-display text-base font-extrabold text-ink-900">
          {formatMoney(item.price, item.currency)}
        </p>

        {item.description && (
          <p className="mt-2 line-clamp-2 text-sm leading-relaxed text-ink-500">
            {item.description}
          </p>
        )}

        <div className="mt-3.5">
          {!item.isAvailable ? (
            <span className="inline-flex items-center gap-1.5 rounded-xl border border-ink-200 bg-cream-50 px-3 py-1.5 text-xs font-semibold text-ink-500">
              Currently unavailable
            </span>
          ) : !restaurant?.open ? (
            <span className="inline-flex items-center gap-1.5 rounded-xl border border-ink-200 bg-cream-50 px-3 py-1.5 text-xs font-semibold text-ink-500">
              Kitchen closed
            </span>
          ) : qty > 0 ? (
            <div className="inline-flex items-center rounded-xl border border-tomato-500 bg-tomato-50">
              <button
                type="button"
                onClick={() => decrementItem(item.id)}
                aria-label={`Remove one ${item.name}`}
                className="flex h-9 w-9 cursor-pointer items-center justify-center rounded-l-xl text-tomato-700 transition hover:bg-tomato-100"
              >
                <Minus className="h-3.5 w-3.5" />
              </button>
              <span className="min-w-[2.25rem] text-center text-sm font-extrabold text-tomato-700">
                {qty}
              </span>
              <button
                type="button"
                disabled={qty >= MAX_ITEM_QTY}
                onClick={() => incrementItem(item.id)}
                aria-label={`Add one more ${item.name}`}
                className="flex h-9 w-9 cursor-pointer items-center justify-center rounded-r-xl text-tomato-700 transition hover:bg-tomato-100 disabled:cursor-not-allowed disabled:opacity-40"
              >
                <Plus className="h-3.5 w-3.5" />
              </button>
            </div>
          ) : (
            <Button
              size="sm"
              disabled={!canOrder}
              leftIcon={<Plus className="h-3.5 w-3.5" />}
              onClick={handleAdd}
            >
              Add to cart
            </Button>
          )}
        </div>
      </div>

      <div className="relative h-28 w-28 shrink-0 overflow-hidden rounded-2xl bg-cream-100 sm:h-32 sm:w-32">
        {showImage ? (
          <img
            src={item.imageUrl!}
            alt={item.name}
            loading="lazy"
            onError={() => setImgFailed(true)}
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="flex h-full w-full flex-col items-center justify-center gap-1 text-ink-400">
            <UtensilsCrossed className="h-6 w-6" />
            <span className="text-[10px] font-semibold uppercase tracking-wider">No photo</span>
          </div>
        )}
      </div>
    </article>
  );
}

export function RestaurantDetailPage() {
  const { restaurantId = '' } = useParams<{ restaurantId: string }>();
  const { isAuthenticated, user } = useAuth();
  const { cart, itemCount, estimatedSubtotal, openDrawer } = useCart();
  const navigate = useNavigate();

  const [vegOnly, setVegOnly] = useState(false);
  const [availableOnly, setAvailableOnly] = useState(false);
  const [selectedCategory, setSelectedCategory] = useState('');
  const [menuSearch, setMenuSearch] = useState('');

  const restaurantQuery = useQuery({
    queryKey: ['restaurant', restaurantId],
    queryFn: ({ signal }) => getRestaurant(restaurantId, signal),
    enabled: Boolean(restaurantId),
  });

  const baseMenuQuery = useQuery({
    queryKey: ['restaurant-menu-all', restaurantId],
    queryFn: ({ signal }) => getRestaurantMenu(restaurantId, {}, signal),
    enabled: Boolean(restaurantId),
  });

  const filteredMenuQuery = useQuery({
    queryKey: ['restaurant-menu', restaurantId, vegOnly, availableOnly, selectedCategory, menuSearch],
    queryFn: ({ signal }) =>
      getRestaurantMenu(
        restaurantId,
        { vegOnly, availableOnly, category: selectedCategory, q: menuSearch },
        signal
      ),
    enabled: Boolean(restaurantId),
  });

  const restaurant = restaurantQuery.data ?? filteredMenuQuery.data?.restaurant;

  const categories = useMemo(() => {
    const items = baseMenuQuery.data?.items ?? [];
    const seen = new Set<string>();
    items.forEach((item) => {
      if (item.category && item.category.trim()) {
        seen.add(item.category.trim());
      }
    });
    return Array.from(seen).sort((a, b) => a.localeCompare(b));
  }, [baseMenuQuery.data?.items]);

  const groupedItems = useMemo(() => {
    const items = filteredMenuQuery.data?.items ?? [];
    const groups = new Map<string, MenuItemResponse[]>();
    items.forEach((item) => {
      const key = item.category?.trim() || 'Menu';
      const existing = groups.get(key) ?? [];
      existing.push(item);
      groups.set(key, existing);
    });
    return Array.from(groups.entries());
  }, [filteredMenuQuery.data?.items]);

  if (restaurantQuery.isLoading && !restaurant) {
    return (
      <div className="mx-auto max-w-5xl px-4 py-10 sm:px-6 lg:px-8">
        <div className="h-52 animate-pulse rounded-3xl bg-cream-200/70" />
        <div className="mt-8 grid gap-4 md:grid-cols-2">
          {Array.from({ length: 4 }).map((_, idx) => (
            <div key={idx} className="h-36 animate-pulse rounded-2xl bg-cream-200/60" />
          ))}
        </div>
      </div>
    );
  }

  if (restaurantQuery.isError) {
    const isNotFound =
      restaurantQuery.error instanceof ApiClientError && restaurantQuery.error.status === 404;

    return (
      <div className="mx-auto max-w-3xl px-4 py-20 text-center sm:px-6">
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
          <Store className="h-8 w-8" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-bold text-ink-950">
          {isNotFound ? 'Restaurant not found' : 'We couldn’t load this restaurant'}
        </h1>
        <p className="mt-2 text-sm text-ink-500">
          {restaurantQuery.error instanceof ApiClientError
            ? restaurantQuery.error.message
            : 'Please try again shortly.'}
        </p>
        <div className="mt-6 flex items-center justify-center gap-3">
          <Link to="/">
            <Button variant="outline" leftIcon={<ArrowLeft className="h-4 w-4" />}>
              Back to restaurants
            </Button>
          </Link>
          {!isNotFound && (
            <Button
              onClick={() => void restaurantQuery.refetch()}
              leftIcon={<RefreshCw className="h-4 w-4" />}
            >
              Try again
            </Button>
          )}
        </div>
      </div>
    );
  }

  const tone = getSurfaceTone(restaurant?.id ?? restaurantId);
  const hasActiveFilters = vegOnly || availableOnly || Boolean(selectedCategory) || Boolean(menuSearch.trim());

  return (
    <div className="mx-auto max-w-5xl px-4 pb-16 pt-6 sm:px-6 lg:px-8">
      <Link
        to="/#restaurants"
        className="inline-flex items-center gap-1.5 text-sm font-semibold text-ink-600 transition hover:text-tomato-600"
      >
        <ArrowLeft className="h-4 w-4" />
        Back to restaurants
      </Link>

      {restaurant && (
        <section className="mt-5 overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-card)]">
          <div className={`relative bg-gradient-to-br ${tone} p-6 sm:p-8`}>
            <div className="flex flex-col gap-5 sm:flex-row sm:items-center sm:justify-between">
              <div className="flex items-start gap-4">
                <div className="flex h-16 w-16 shrink-0 items-center justify-center rounded-2xl bg-white/90 font-display text-2xl font-extrabold shadow-sm backdrop-blur-sm">
                  {getInitials(restaurant.restaurantName)}
                </div>
                <div>
                  <span
                    className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold shadow-sm ${
                      restaurant.open
                        ? 'bg-white/95 text-herb-700'
                        : 'bg-ink-950/85 text-white'
                    }`}
                  >
                    <span
                      className={`h-1.5 w-1.5 rounded-full ${
                        restaurant.open ? 'bg-herb-600' : 'bg-ink-400'
                      }`}
                    />
                    {restaurant.open ? 'Open now' : 'Currently closed'}
                  </span>
                  <h1 className="mt-2.5 font-display text-2xl font-extrabold tracking-tight text-ink-950 sm:text-3xl">
                    {restaurant.restaurantName}
                  </h1>
                </div>
              </div>
            </div>
          </div>

          <div className="space-y-4 p-6 sm:p-8">
            {restaurant.description && (
              <p className="max-w-3xl text-sm leading-relaxed text-ink-600 sm:text-[15px]">
                {restaurant.description}
              </p>
            )}

            <div className="flex flex-wrap items-center gap-x-6 gap-y-2.5 text-sm text-ink-600">
              {restaurant.addressLine && (
                <span className="inline-flex items-center gap-2">
                  <MapPin className="h-4 w-4 text-tomato-500" />
                  {restaurant.addressLine}
                </span>
              )}
              {restaurant.contactPhone && (
                <span className="inline-flex items-center gap-2">
                  <Phone className="h-4 w-4 text-tomato-500" />
                  {restaurant.contactPhone}
                </span>
              )}
            </div>

            {!restaurant.open ? (
              <StatusBanner tone="warning">
                This kitchen is closed right now. You can browse their menu for later.
              </StatusBanner>
            ) : !isAuthenticated ? (
              <StatusBanner tone="info">
                <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                  <span>Add dishes to your cart now — sign in when you’re ready to place your order.</span>
                  <Link to="/signup" className="shrink-0">
                    <Button size="sm">Create account</Button>
                  </Link>
                </div>
              </StatusBanner>
            ) : user && !user.emailVerified ? (
              <StatusBanner tone="warning">
                <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                  <span>Verify your email address before placing an order.</span>
                  <Link to="/verify-email" className="shrink-0">
                    <Button size="sm" variant="outline">
                      Verify email
                    </Button>
                  </Link>
                </div>
              </StatusBanner>
            ) : null}
          </div>
        </section>
      )}

      {/* Menu section */}
      <section className="mt-8">
        <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
          <h2 className="font-display text-2xl font-bold text-ink-950">Menu</h2>

          <div className="flex flex-wrap items-center gap-2.5">
            <div className="relative flex-1 sm:w-64 sm:flex-none">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-400" />
              <input
                type="text"
                value={menuSearch}
                onChange={(e) => setMenuSearch(e.target.value)}
                placeholder="Search dishes..."
                aria-label="Search menu items"
                className="h-10 w-full rounded-full border border-ink-200 bg-white pl-9 pr-8 text-sm text-ink-900 placeholder:text-ink-400 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
              />
              {menuSearch && (
                <button
                  type="button"
                  onClick={() => setMenuSearch('')}
                  aria-label="Clear dish search"
                  className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-full p-0.5 text-ink-400 hover:bg-cream-100"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              )}
            </div>

            <button
              type="button"
              onClick={() => setVegOnly((prev) => !prev)}
              aria-pressed={vegOnly}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-full border px-3.5 py-2 text-xs font-semibold transition ${
                vegOnly
                  ? 'border-herb-600 bg-herb-50 text-herb-700'
                  : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
              }`}
            >
              <VegBadge isVeg />
              Veg only
            </button>

            <button
              type="button"
              onClick={() => setAvailableOnly((prev) => !prev)}
              aria-pressed={availableOnly}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-full border px-3.5 py-2 text-xs font-semibold transition ${
                availableOnly
                  ? 'border-tomato-500 bg-tomato-50 text-tomato-700'
                  : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
              }`}
            >
              Available only
            </button>
          </div>
        </div>

        {categories.length > 0 && (
          <div className="no-scrollbar mt-4 flex gap-2 overflow-x-auto pb-1">
            <button
              type="button"
              onClick={() => setSelectedCategory('')}
              className={`shrink-0 cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition ${
                selectedCategory === ''
                  ? 'border-ink-950 bg-ink-950 text-white'
                  : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
              }`}
            >
              All categories
            </button>
            {categories.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setSelectedCategory(cat)}
                className={`shrink-0 cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition ${
                  selectedCategory === cat
                    ? 'border-ink-950 bg-ink-950 text-white'
                    : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
                }`}
              >
                {cat}
              </button>
            ))}
          </div>
        )}

        {filteredMenuQuery.isLoading && (
          <div className="mt-6 grid gap-4 md:grid-cols-2">
            {Array.from({ length: 4 }).map((_, idx) => (
              <div key={idx} className="h-36 animate-pulse rounded-2xl bg-cream-200/70" />
            ))}
          </div>
        )}

        {filteredMenuQuery.isError && (
          <div className="mt-6 rounded-2xl border border-tomato-200 bg-white p-6 text-center">
            <p className="text-sm font-semibold text-ink-900">Unable to load menu items.</p>
            <Button
              variant="outline"
              size="sm"
              className="mt-3"
              onClick={() => void filteredMenuQuery.refetch()}
            >
              Try again
            </Button>
          </div>
        )}

        {!filteredMenuQuery.isLoading && !filteredMenuQuery.isError && groupedItems.length === 0 && (
          <div className="mt-6 rounded-3xl border border-dashed border-ink-200 bg-white px-6 py-12 text-center">
            <UtensilsCrossed className="mx-auto h-8 w-8 text-ink-400" />
            <h3 className="mt-3 font-display text-lg font-bold text-ink-950">
              {hasActiveFilters ? 'No dishes match your filters' : 'Menu coming soon'}
            </h3>
            <p className="mt-1 text-sm text-ink-500">
              {hasActiveFilters
                ? 'Try clearing your search or dietary filters.'
                : 'This kitchen hasn’t published dishes yet.'}
            </p>
            {hasActiveFilters && (
              <Button
                variant="outline"
                size="sm"
                className="mt-4"
                onClick={() => {
                  setVegOnly(false);
                  setAvailableOnly(false);
                  setSelectedCategory('');
                  setMenuSearch('');
                }}
              >
                Clear filters
              </Button>
            )}
          </div>
        )}

        {!filteredMenuQuery.isLoading && !filteredMenuQuery.isError && groupedItems.length > 0 && (
          <div className="mt-6 space-y-8">
            {groupedItems.map(([category, items]) => (
              <div key={category}>
                <div className="mb-3 flex items-baseline justify-between border-b border-cream-200 pb-2">
                  <h3 className="font-display text-lg font-bold text-ink-900">{category}</h3>
                  <span className="text-xs font-medium text-ink-400">
                    {items.length} {items.length === 1 ? 'dish' : 'dishes'}
                  </span>
                </div>
                <div className="grid gap-4 md:grid-cols-2">
                  {items.map((item) => (
                    <MenuItemCard key={item.id} item={item} restaurant={restaurant} />
                  ))}
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Sticky bottom cart bar when this restaurant has items in the cart */}
      {cart && cart.restaurantId === restaurantId && itemCount > 0 && (
        <div className="fixed inset-x-0 bottom-4 z-30 mx-auto max-w-2xl px-4">
          <div className="animate-fade-up flex items-center justify-between gap-4 rounded-2xl bg-ink-950 px-5 py-3.5 text-white shadow-[var(--shadow-float)]">
            <button
              type="button"
              onClick={openDrawer}
              className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 text-left"
            >
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-tomato-500">
                <ShoppingBag className="h-5 w-5" />
              </span>
              <div className="min-w-0">
                <p className="text-sm font-extrabold">
                  {itemCount} {itemCount === 1 ? 'item' : 'items'} ·{' '}
                  {formatMoney(estimatedSubtotal, cart.currency)}
                </p>
                <p className="truncate text-xs text-white/65">
                  Est. subtotal · Tap to review cart
                </p>
              </div>
            </button>
            <Button
              size="sm"
              rightIcon={<ArrowRight className="h-4 w-4" />}
              onClick={() => navigate('/checkout')}
            >
              Checkout
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
