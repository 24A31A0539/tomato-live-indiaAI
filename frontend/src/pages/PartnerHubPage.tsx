import { ArrowRight, Bike, CheckCircle2, Store } from 'lucide-react';
import { Link } from 'react-router-dom';
import partnerRestaurantImg from '../assets/partner-restaurant.jpg';
import partnerRiderImg from '../assets/partner-rider.jpg';
import { Button } from '../components/ui/Button';

export function PartnerHubPage() {
  return (
    <div className="mx-auto max-w-6xl px-4 py-12 sm:px-6 lg:px-8">
      <div className="max-w-2xl">
        <p className="text-xs font-bold uppercase tracking-[0.16em] text-tomato-600">
          Grow with Tomato Live
        </p>
        <h1 className="mt-2 font-display text-3xl font-extrabold tracking-tight text-ink-950 sm:text-5xl">
          Cook, deliver, and earn in your neighbourhood.
        </h1>
        <p className="mt-4 text-base leading-relaxed text-ink-600">
          Start with one Tomato Live account and apply as a restaurant partner or a delivery
          partner anytime — no duplicate accounts needed.
        </p>
      </div>

      <div className="mt-10 grid gap-8 md:grid-cols-2">
        {/* Restaurant Partner */}
        <article className="group flex flex-col overflow-hidden rounded-[28px] border border-ink-200/80 bg-white shadow-[var(--shadow-card)]">
          <div className="aspect-[16/10] overflow-hidden bg-cream-100">
            <img
              src={partnerRestaurantImg}
              alt="Chef plating a fresh dish in a contemporary kitchen"
              className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-[1.03]"
            />
          </div>
          <div className="flex flex-1 flex-col p-7">
            <span className="inline-flex w-fit items-center gap-1.5 rounded-full bg-tomato-50 px-3 py-1 text-xs font-semibold text-tomato-700">
              <Store className="h-3.5 w-3.5" />
              For kitchens &amp; cafés
            </span>
            <h2 className="mt-3 font-display text-2xl font-bold text-ink-950">
              Become a restaurant partner
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              Reach hungry neighbours with a clean storefront, live menu updates, and straightforward
              order handoffs.
            </p>
            <ul className="mt-5 space-y-2 text-sm text-ink-700">
              {[
                'Simple application reviewed by our team',
                'Manage your own menu, pricing, and opening hours',
                'Keep using your account to order as a customer',
              ].map((item) => (
                <li key={item} className="flex items-start gap-2">
                  <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-herb-600" />
                  <span>{item}</span>
                </li>
              ))}
            </ul>
            <Link to="/partner/restaurant" className="mt-7">
              <Button className="w-full" rightIcon={<ArrowRight className="h-4 w-4" />}>
                Apply as a restaurant
              </Button>
            </Link>
          </div>
        </article>

        {/* Delivery Partner */}
        <article className="group flex flex-col overflow-hidden rounded-[28px] border border-ink-200/80 bg-white shadow-[var(--shadow-card)]">
          <div className="aspect-[16/10] overflow-hidden bg-cream-100">
            <img
              src={partnerRiderImg}
              alt="Smiling delivery partner beside a scooter with a red insulated bag"
              className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-[1.03]"
            />
          </div>
          <div className="flex flex-1 flex-col p-7">
            <span className="inline-flex w-fit items-center gap-1.5 rounded-full bg-herb-50 px-3 py-1 text-xs font-semibold text-herb-700">
              <Bike className="h-3.5 w-3.5" />
              For riders &amp; drivers
            </span>
            <h2 className="mt-3 font-display text-2xl font-bold text-ink-950">
              Deliver with Tomato Live
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              Choose your preferred vehicle — bicycle, scooter, motorcycle, or car — and connect
              with local kitchens near you.
            </p>
            <ul className="mt-5 space-y-2 text-sm text-ink-700">
              {[
                'No vehicle plate or license needed for bicycles',
                'Clear approval status right inside your profile',
                'Seamless switching between customer and rider views',
              ].map((item) => (
                <li key={item} className="flex items-start gap-2">
                  <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-herb-600" />
                  <span>{item}</span>
                </li>
              ))}
            </ul>
            <Link to="/partner/rider" className="mt-7">
              <Button
                variant="secondary"
                className="w-full"
                rightIcon={<ArrowRight className="h-4 w-4" />}
              >
                Apply as a delivery partner
              </Button>
            </Link>
          </div>
        </article>
      </div>
    </div>
  );
}
