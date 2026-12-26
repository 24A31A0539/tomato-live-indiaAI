import { Link } from 'react-router-dom';
import { BrandLogo } from './BrandLogo';

export function Footer() {
  return (
    <footer className="mt-20 border-t border-ink-200/60 bg-ink-950 text-white">
      <div className="mx-auto max-w-7xl px-4 py-12 sm:px-6 lg:px-8">
        <div className="grid gap-10 md:grid-cols-4">
          <div className="md:col-span-2">
            <BrandLogo inverted />
            <p className="mt-4 max-w-md text-sm leading-relaxed text-white/65">
              Good food brings neighbourhoods together. Discover local kitchens, browse fresh
              menus, and enjoy a simple, welcoming way to eat well every day.
            </p>
          </div>

          <div>
            <h3 className="font-display text-sm font-bold uppercase tracking-wider text-white/90">
              For Customers
            </h3>
            <ul className="mt-4 space-y-2.5 text-sm text-white/65">
              <li>
                <Link to="/#restaurants" className="transition hover:text-white">
                  Browse restaurants
                </Link>
              </li>
              <li>
                <Link to="/profile" className="transition hover:text-white">
                  My account
                </Link>
              </li>
              <li>
                <Link to="/login" className="transition hover:text-white">
                  Log in
                </Link>
              </li>
              <li>
                <Link to="/signup" className="transition hover:text-white">
                  Create account
                </Link>
              </li>
              <li>
                <Link to="/verify-email" className="transition hover:text-white">
                  Email verification
                </Link>
              </li>
            </ul>
          </div>

          <div>
            <h3 className="font-display text-sm font-bold uppercase tracking-wider text-white/90">
              Partner with us
            </h3>
            <ul className="mt-4 space-y-2.5 text-sm text-white/65">
              <li>
                <Link to="/partner/restaurant" className="transition hover:text-white">
                  Add your restaurant
                </Link>
              </li>
              <li>
                <Link to="/partner/rider" className="transition hover:text-white">
                  Deliver with Tomato Live
                </Link>
              </li>
              <li>
                <Link to="/partner" className="transition hover:text-white">
                  Partner overview
                </Link>
              </li>
            </ul>
          </div>
        </div>

        <div className="mt-10 flex flex-col items-start justify-between gap-3 border-t border-white/10 pt-6 text-xs text-white/50 sm:flex-row sm:items-center">
          <p>&copy; {new Date().getFullYear()} Tomato Live. Crafted for local kitchens and food lovers.</p>
          <p>Fresh menus · Trusted local partners</p>
        </div>
      </div>
    </footer>
  );
}
