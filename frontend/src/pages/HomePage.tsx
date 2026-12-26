import {
  ArrowRight,
  Bike,
  CakeSlice,
  Clock,
  Flame,
  Leaf,
  Pizza,
  RefreshCw,
  Sandwich,
  Search,
  ShieldCheck,
  Soup,
  Sparkles,
  Store,
  UtensilsCrossed,
  X,
} from 'lucide-react';
import { useEffect, useState, type ComponentType } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import heroSpreadImg from '../assets/hero-spread.jpg';
import partnerRestaurantImg from '../assets/partner-restaurant.jpg';
import partnerRiderImg from '../assets/partner-rider.jpg';
import { listRestaurants } from '../api/restaurants';
import { RestaurantCard } from '../components/RestaurantCard';
import { Button } from '../components/ui/Button';
import { StatusBanner } from '../components/ui/StatusBanner';
import { useAuth } from '../context/AuthContext';
import { ApiClientError } from '../lib/apiClient';

interface DiscoveryCategory {
  label: string;
  query: string;
  icon: ComponentType<{ className?: string }>;
  tone: string;
}

const DISCOVERY_CATEGORIES: DiscoveryCategory[] = [
  { label: 'All kitchens', query: '', icon: UtensilsCrossed, tone: 'bg-ink-950 text-white' },
  { label: 'Biryani', query: 'Biryani', icon: Flame, tone: 'bg-tomato-100 text-tomato-700' },
  { label: 'Pizza', query: 'Pizza', icon: Pizza, tone: 'bg-saffron-100 text-amber-800' },
  { label: 'Burgers', query: 'Burger', icon: Sandwich, tone: 'bg-orange-100 text-orange-800' },
  { label: 'South Indian', query: 'South Indian', icon: Sparkles, tone: 'bg-herb-100 text-herb-700' },
  { label: 'Chinese', query: 'Chinese', icon: Soup, tone: 'bg-rose-100 text-rose-700' },
  { label: 'Healthy', query: 'Healthy', icon: Leaf, tone: 'bg-emerald-100 text-emerald-700' },
  { label: 'Desserts', query: 'Dessert', icon: CakeSlice, tone: 'bg-pink-100 text-pink-700' },
];

const PAGE_SIZE = 12;

export function HomePage() {
  const { user, isAuthenticated } = useAuth();
  const [searchParams, setSearchParams] = useSearchParams();
  const location = useLocation();

  const urlQuery = searchParams.get('q') ?? '';
  const openOnly = searchParams.get('openOnly') === 'true';
  const page = Math.max(0, Number.parseInt(searchParams.get('page') ?? '0', 10) || 0);

  const [searchInput, setSearchInput] = useState(urlQuery);

  useEffect(() => {
    setSearchInput(urlQuery);
  }, [urlQuery]);

  useEffect(() => {
    if (location.hash === '#restaurants') {
      document.getElementById('restaurants')?.scrollIntoView({ behavior: 'smooth' });
    }
  }, [location.hash]);

  const { data, isLoading, isError, error, refetch, isFetching } = useQuery({
    queryKey: ['restaurants', urlQuery, openOnly, page],
    queryFn: ({ signal }) =>
      listRestaurants({ q: urlQuery, openOnly, page, size: PAGE_SIZE }, signal),
    staleTime: 15_000,
  });

  const updateParams = (updates: { q?: string; openOnly?: boolean; page?: number }) => {
    const next = new URLSearchParams(searchParams);
    if (updates.q !== undefined) {
      if (updates.q.trim()) next.set('q', updates.q.trim());
      else next.delete('q');
    }
    if (updates.openOnly !== undefined) {
      if (updates.openOnly) next.set('openOnly', 'true');
      else next.delete('openOnly');
    }
    if (updates.page !== undefined) {
      if (updates.page > 0) next.set('page', String(updates.page));
      else next.delete('page');
    }
    setSearchParams(next, { replace: true });
  };

  const handleSearchSubmit = (event: React.FormEvent) => {
    event.preventDefault();
    updateParams({ q: searchInput, page: 0 });
    document.getElementById('restaurants')?.scrollIntoView({ behavior: 'smooth' });
  };

  const handleCategoryClick = (query: string) => {
    setSearchInput(query);
    updateParams({ q: query, page: 0 });
    document.getElementById('restaurants')?.scrollIntoView({ behavior: 'smooth' });
  };

  const handleClearFilters = () => {
    setSearchInput('');
    updateParams({ q: '', openOnly: false, page: 0 });
  };

  const hasFilters = Boolean(urlQuery.trim()) || openOnly;

  return (
    <div className="pb-6">
      {/* Slim email verification reminder only when signed in & unverified */}
      {isAuthenticated && user && !user.emailVerified && (
        <div className="mx-auto max-w-7xl px-4 pt-4 sm:px-6 lg:px-8">
          <StatusBanner tone="warning" title="Please verify your email">
            Confirm <strong>{user.email}</strong> so you’re all set for ordering and partner
            applications.{' '}
            <Link to="/verify-email" className="font-semibold underline underline-offset-2">
              Verify now
            </Link>
          </StatusBanner>
        </div>
      )}

      {/* Hero Section */}
      <section className="relative overflow-hidden">
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-x-0 top-0 -z-10 h-[560px] bg-[radial-gradient(ellipse_75%_60%_at_18%_12%,rgba(255,201,186,0.45),transparent_60%),radial-gradient(ellipse_60%_50%_at_85%_18%,rgba(254,240,209,0.58),transparent_62%)]"
        />

        <div className="mx-auto grid max-w-7xl items-center gap-10 px-4 pb-12 pt-8 sm:px-6 lg:grid-cols-12 lg:gap-12 lg:px-8 lg:pb-16 lg:pt-12">
          <div className="animate-fade-up lg:col-span-6">
            <span className="inline-flex items-center gap-2 rounded-full border border-tomato-200/80 bg-white/90 px-3.5 py-1.5 text-xs font-semibold text-tomato-600 shadow-sm">
              <Sparkles className="h-3.5 w-3.5" />
              Freshly cooked by neighbourhood kitchens
            </span>

            <h1 className="mt-5 font-display text-4xl font-extrabold leading-[1.06] tracking-tight text-ink-950 sm:text-5xl lg:text-[58px]">
              Your favourite local flavours,{' '}
              <span className="text-tomato-500">delivered warm.</span>
            </h1>

            <p className="mt-5 max-w-lg text-base leading-relaxed text-ink-600 sm:text-lg">
              Explore trusted kitchens around you, browse honest menus with clear pricing and veg
              options, and discover new favourites every day.
            </p>

            {/* Primary search bar */}
            <form
              onSubmit={handleSearchSubmit}
              className="mt-8 flex max-w-xl flex-col gap-2.5 rounded-2xl border border-ink-200/90 bg-white p-2 shadow-[var(--shadow-card)] sm:flex-row sm:items-center"
            >
              <div className="relative flex flex-1 items-center">
                <Search className="pointer-events-none absolute left-3.5 h-5 w-5 text-ink-400" />
                <input
                  type="text"
                  value={searchInput}
                  onChange={(e) => setSearchInput(e.target.value)}
                  placeholder="Search restaurants or cuisines..."
                  aria-label="Search restaurants"
                  className="h-11 w-full bg-transparent pl-11 pr-8 text-sm text-ink-950 placeholder:text-ink-400 focus:outline-none"
                />
                {searchInput && (
                  <button
                    type="button"
                    onClick={() => {
                      setSearchInput('');
                      if (urlQuery) updateParams({ q: '', page: 0 });
                    }}
                    aria-label="Clear search text"
                    className="absolute right-2 rounded-full p-1 text-ink-400 hover:bg-cream-100 hover:text-ink-700"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}
              </div>
              <Button type="submit" size="md" rightIcon={<ArrowRight className="h-4 w-4" />}>
                Find food
              </Button>
            </form>

            <div className="mt-7 flex flex-wrap items-center gap-x-6 gap-y-2.5 text-sm font-medium text-ink-600">
              <span className="inline-flex items-center gap-2">
                <Store className="h-4 w-4 text-tomato-500" />
                Verified kitchens
              </span>
              <span className="inline-flex items-center gap-2">
                <Clock className="h-4 w-4 text-herb-600" />
                Up-to-date menus
              </span>
              <span className="inline-flex items-center gap-2">
                <ShieldCheck className="h-4 w-4 text-saffron-500" />
                Safe &amp; welcoming
              </span>
            </div>
          </div>

          {/* Editorial food photography */}
          <div className="animate-fade-up lg:col-span-6" style={{ animationDelay: '80ms' }}>
            <div className="relative overflow-hidden rounded-[32px] border border-white/80 bg-white p-2 shadow-[var(--shadow-float)]">
              <div className="aspect-[16/11] overflow-hidden rounded-[24px] bg-cream-100">
                <img
                  src={heroSpreadImg}
                  alt="Warm table spread with fragrant biryani, creamy paneer curry, wood-fired flatbreads, green chutney, and heirloom tomato salad"
                  className="h-full w-full object-cover"
                />
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* Food Discovery Categories */}
      <section className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8" aria-label="Food discovery">
        <div className="flex items-end justify-between gap-4">
          <div>
            <h2 className="font-display text-2xl font-bold tracking-tight text-ink-950">
              What are you craving?
            </h2>
            <p className="mt-1 text-sm text-ink-500">
              Tap a category to filter kitchens, or open any restaurant to browse its dishes.
            </p>
          </div>
        </div>

        <div className="no-scrollbar mt-5 flex gap-3 overflow-x-auto pb-2">
          {DISCOVERY_CATEGORIES.map((category) => {
            const Icon = category.icon;
            const active = urlQuery.trim().toLowerCase() === category.query.toLowerCase();
            return (
              <button
                key={category.label}
                type="button"
                onClick={() => handleCategoryClick(category.query)}
                className={`group flex shrink-0 cursor-pointer items-center gap-2.5 rounded-2xl border px-4 py-2.5 text-sm font-semibold transition-all duration-150 ${
                  active
                    ? 'border-tomato-500 bg-tomato-50 text-tomato-700 shadow-sm'
                    : 'border-ink-200/90 bg-white text-ink-800 hover:border-tomato-200 hover:bg-cream-50'
                }`}
              >
                <span
                  className={`flex h-8 w-8 items-center justify-center rounded-xl transition-transform duration-150 group-hover:scale-105 ${category.tone}`}
                >
                  <Icon className="h-4 w-4" />
                </span>
                <span>{category.label}</span>
              </button>
            );
          })}
        </div>
      </section>

      {/* Restaurant Listing Section */}
      <section
        id="restaurants"
        className="mx-auto max-w-7xl scroll-mt-20 px-4 pt-10 sm:px-6 lg:px-8"
      >
        <div className="flex flex-col gap-4 border-b border-cream-200 pb-5 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <h2 className="font-display text-2xl font-bold tracking-tight text-ink-950 sm:text-3xl">
              {urlQuery.trim() ? `Kitchens matching “${urlQuery.trim()}”` : 'Popular local kitchens'}
            </h2>
            <p className="mt-1 text-sm text-ink-500">
              {isLoading
                ? 'Finding kitchens near you...'
                : data
                  ? `${data.totalElements} ${data.totalElements === 1 ? 'restaurant' : 'restaurants'} ready to explore`
                  : 'Explore kitchens serving fresh dishes'}
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              onClick={() => updateParams({ openOnly: !openOnly, page: 0 })}
              aria-pressed={openOnly}
              className={`inline-flex cursor-pointer items-center gap-2 rounded-full border px-4 py-2 text-sm font-semibold transition ${
                openOnly
                  ? 'border-herb-600 bg-herb-50 text-herb-700'
                  : 'border-ink-200 bg-white text-ink-700 hover:border-ink-400'
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${openOnly ? 'bg-herb-600' : 'bg-ink-400'}`}
              />
              Open now only
            </button>

            {hasFilters && (
              <Button variant="ghost" size="sm" onClick={handleClearFilters}>
                Clear filters
              </Button>
            )}
          </div>
        </div>

        {/* Loading skeletons */}
        {isLoading && (
          <div className="mt-8 grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
            {Array.from({ length: 6 }).map((_, idx) => (
              <div
                key={idx}
                className="overflow-hidden rounded-3xl border border-ink-200/70 bg-white"
              >
                <div className="h-44 animate-pulse bg-cream-200/70" />
                <div className="space-y-3 p-5">
                  <div className="h-5 w-2/3 animate-pulse rounded-lg bg-cream-200/80" />
                  <div className="h-4 w-full animate-pulse rounded-lg bg-cream-100" />
                  <div className="h-4 w-4/5 animate-pulse rounded-lg bg-cream-100" />
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Error state */}
        {isError && !isLoading && (
          <div className="mt-8 rounded-3xl border border-tomato-200 bg-white p-8 text-center shadow-[var(--shadow-soft)]">
            <p className="font-display text-xl font-bold text-ink-950">
              We couldn’t load restaurants right now
            </p>
            <p className="mx-auto mt-2 max-w-md text-sm text-ink-500">
              {error instanceof ApiClientError
                ? error.message
                : 'Please check your connection and try again in a moment.'}
            </p>
            <Button
              variant="outline"
              size="sm"
              className="mt-5"
              onClick={() => void refetch()}
              isLoading={isFetching}
              leftIcon={<RefreshCw className="h-4 w-4" />}
            >
              Try again
            </Button>
          </div>
        )}

        {/* Empty state */}
        {!isLoading && !isError && data && data.content.length === 0 && (
          <div className="mt-8 rounded-3xl border border-dashed border-ink-200 bg-white px-6 py-14 text-center">
            <div className="mx-auto flex h-14 w-14 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
              <Store className="h-7 w-7" />
            </div>
            <h3 className="mt-4 font-display text-xl font-bold text-ink-950">
              {hasFilters ? 'No matching restaurants yet' : 'Opening soon in your area'}
            </h3>
            <p className="mx-auto mt-2 max-w-md text-sm leading-relaxed text-ink-500">
              {hasFilters
                ? 'Try another search term or turn off the “Open now only” filter.'
                : 'Local kitchens are still joining Tomato Live. Own a restaurant? Apply below to be among the first to welcome hungry neighbours.'}
            </p>
            <div className="mt-6 flex flex-wrap justify-center gap-3">
              {hasFilters ? (
                <Button variant="outline" size="sm" onClick={handleClearFilters}>
                  Reset filters
                </Button>
              ) : (
                <Link to="/partner/restaurant">
                  <Button size="sm" rightIcon={<ArrowRight className="h-4 w-4" />}>
                    Add your restaurant
                  </Button>
                </Link>
              )}
            </div>
          </div>
        )}

        {/* Populated grid */}
        {!isLoading && !isError && data && data.content.length > 0 && (
          <>
            <div
              className={`mt-8 grid gap-6 transition-opacity sm:grid-cols-2 lg:grid-cols-3 ${
                isFetching ? 'opacity-70' : 'opacity-100'
              }`}
            >
              {data.content.map((restaurant) => (
                <RestaurantCard key={restaurant.id} restaurant={restaurant} />
              ))}
            </div>

            {data.totalPages > 1 && (
              <div className="mt-10 flex items-center justify-center gap-3">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={page <= 0}
                  onClick={() => updateParams({ page: page - 1 })}
                >
                  Previous
                </Button>
                <span className="text-sm font-medium text-ink-600">
                  Page {data.page + 1} of {data.totalPages}
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={page + 1 >= data.totalPages}
                  onClick={() => updateParams({ page: page + 1 })}
                >
                  Next
                </Button>
              </div>
            )}
          </>
        )}
      </section>

      {/* Partner Entry Points */}
      <section className="mx-auto max-w-7xl px-4 pt-16 sm:px-6 lg:px-8">
        <div className="grid gap-6 md:grid-cols-2">
          <Link
            to="/partner/restaurant"
            className="group relative overflow-hidden rounded-[28px] border border-ink-200/80 bg-white shadow-[var(--shadow-card)] transition hover:-translate-y-0.5 hover:border-tomato-200"
          >
            <div className="aspect-[16/9] overflow-hidden bg-cream-100">
              <img
                src={partnerRestaurantImg}
                alt="Chef garnishing a dish in a sunlit kitchen"
                className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-[1.03]"
              />
            </div>
            <div className="p-6 sm:p-7">
              <span className="inline-flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-tomato-600">
                <Store className="h-3.5 w-3.5" />
                For restaurants
              </span>
              <h3 className="mt-2 font-display text-2xl font-bold text-ink-950">
                Become a restaurant partner
              </h3>
              <p className="mt-1.5 text-sm leading-relaxed text-ink-600">
                Share your kitchen with local food lovers and manage your menu in one place.
              </p>
              <span className="mt-4 inline-flex items-center gap-1.5 text-sm font-semibold text-tomato-600 group-hover:gap-2 transition-all">
                Start your application
                <ArrowRight className="h-4 w-4" />
              </span>
            </div>
          </Link>

          <Link
            to="/partner/rider"
            className="group relative overflow-hidden rounded-[28px] border border-ink-200/80 bg-white shadow-[var(--shadow-card)] transition hover:-translate-y-0.5 hover:border-tomato-200"
          >
            <div className="aspect-[16/9] overflow-hidden bg-cream-100">
              <img
                src={partnerRiderImg}
                alt="Smiling delivery partner beside a scooter with a tomato-red bag"
                className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-[1.03]"
              />
            </div>
            <div className="p-6 sm:p-7">
              <span className="inline-flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-herb-700">
                <Bike className="h-3.5 w-3.5" />
                For riders
              </span>
              <h3 className="mt-2 font-display text-2xl font-bold text-ink-950">
                Become a delivery partner
              </h3>
              <p className="mt-1.5 text-sm leading-relaxed text-ink-600">
                Deliver on a bicycle, scooter, motorcycle, or car and stay connected to your city.
              </p>
              <span className="mt-4 inline-flex items-center gap-1.5 text-sm font-semibold text-herb-700 group-hover:gap-2 transition-all">
                Apply to deliver
                <ArrowRight className="h-4 w-4" />
              </span>
            </div>
          </Link>
        </div>
      </section>
    </div>
  );
}
