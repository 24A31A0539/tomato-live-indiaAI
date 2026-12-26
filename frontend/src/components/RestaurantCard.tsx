import { ArrowUpRight, MapPin, Utensils } from 'lucide-react';
import { Link } from 'react-router-dom';
import { getInitials, getSurfaceTone } from '../lib/format';
import type { RestaurantResponse } from '../types/api';

interface RestaurantCardProps {
  restaurant: RestaurantResponse;
}

export function RestaurantCard({ restaurant }: RestaurantCardProps) {
  const tone = getSurfaceTone(restaurant.id);
  const initials = getInitials(restaurant.restaurantName);

  return (
    <Link
      to={`/restaurants/${restaurant.id}`}
      className="group flex flex-col overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)] transition-all duration-200 hover:-translate-y-0.5 hover:border-tomato-200 hover:shadow-[var(--shadow-card)] focus:outline-none focus-visible:ring-2 focus-visible:ring-tomato-500"
    >
      <div className={`relative flex h-44 items-center justify-center bg-gradient-to-br ${tone} p-6`}>
        <div
          aria-hidden="true"
          className="absolute inset-0 opacity-[0.06]"
          style={{
            backgroundImage:
              'radial-gradient(circle at 2px 2px, currentColor 1px, transparent 0)',
            backgroundSize: '20px 20px',
          }}
        />
        <div className="relative flex flex-col items-center gap-2 text-center">
          <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-white/85 font-display text-2xl font-extrabold shadow-sm backdrop-blur-sm transition-transform duration-200 group-hover:scale-105">
            {initials}
          </div>
          <span className="inline-flex items-center gap-1 rounded-full bg-white/80 px-2.5 py-0.5 text-[11px] font-semibold backdrop-blur-sm">
            <Utensils className="h-3 w-3" />
            Local kitchen
          </span>
        </div>

        <span
          className={`absolute left-4 top-4 inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold shadow-sm backdrop-blur-sm ${
            restaurant.open
              ? 'bg-white/95 text-herb-700'
              : 'bg-ink-950/80 text-white'
          }`}
        >
          <span
            className={`h-1.5 w-1.5 rounded-full ${
              restaurant.open ? 'bg-herb-600' : 'bg-ink-400'
            }`}
          />
          {restaurant.open ? 'Open now' : 'Closed'}
        </span>
      </div>

      <div className="flex flex-1 flex-col p-5">
        <div className="flex items-start justify-between gap-3">
          <h3 className="font-display text-lg font-bold leading-snug text-ink-950 transition-colors group-hover:text-tomato-600">
            {restaurant.restaurantName}
          </h3>
          <span className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-cream-100 text-ink-500 transition-colors group-hover:bg-tomato-500 group-hover:text-white">
            <ArrowUpRight className="h-4 w-4" />
          </span>
        </div>

        <p className="mt-2 line-clamp-2 text-sm leading-relaxed text-ink-500">
          {restaurant.description?.trim()
            ? restaurant.description
            : 'Explore fresh dishes, veg indicators, and today’s availability.'}
        </p>

        <div className="mt-auto pt-4">
          <div className="flex items-start gap-1.5 border-t border-cream-100 pt-3 text-xs text-ink-500">
            <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-tomato-500" />
            <span className="line-clamp-1">
              {restaurant.addressLine?.trim() ? restaurant.addressLine : 'View restaurant details'}
            </span>
          </div>
        </div>
      </div>
    </Link>
  );
}
