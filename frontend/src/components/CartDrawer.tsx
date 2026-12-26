import { ArrowRight, Minus, Plus, ShoppingBag, Store, Trash2, X } from 'lucide-react';
import { useEffect } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { MAX_ITEM_QTY, useCart } from '../context/CartContext';
import { formatMoney } from '../lib/format';
import { Button } from './ui/Button';
import { VegBadge } from './ui/VegBadge';

export function CartDrawer() {
  const {
    cart,
    itemCount,
    estimatedSubtotal,
    isDrawerOpen,
    closeDrawer,
    incrementItem,
    decrementItem,
    removeItem,
    clearCart,
  } = useCart();
  const navigate = useNavigate();

  useEffect(() => {
    if (!isDrawerOpen) return;
    const handleKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') closeDrawer();
    };
    document.addEventListener('keydown', handleKey);
    return () => document.removeEventListener('keydown', handleKey);
  }, [isDrawerOpen, closeDrawer]);

  if (!isDrawerOpen) return null;

  const handleProceedToCheckout = () => {
    closeDrawer();
    navigate('/checkout');
  };

  return (
    <div
      className="animate-fade-in fixed inset-0 z-50 flex justify-end bg-ink-950/45 backdrop-blur-[2px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="cart-drawer-title"
      onClick={closeDrawer}
    >
      <aside
        className="flex h-full w-full max-w-md flex-col bg-white shadow-[var(--shadow-float)]"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-cream-200 px-5 py-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-tomato-50 text-tomato-500">
              <ShoppingBag className="h-4 w-4" />
            </span>
            <div>
              <h2 id="cart-drawer-title" className="font-display text-lg font-extrabold text-ink-950">
                Your cart
              </h2>
              <p className="text-xs text-ink-500">
                {itemCount} {itemCount === 1 ? 'item' : 'items'}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={closeDrawer}
            aria-label="Close cart"
            className="rounded-xl p-1.5 text-ink-400 transition hover:bg-cream-100 hover:text-ink-700"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Body */}
        {!cart || cart.items.length === 0 ? (
          <div className="flex flex-1 flex-col items-center justify-center px-6 text-center">
            <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-cream-100 text-ink-400">
              <ShoppingBag className="h-8 w-8" />
            </div>
            <h3 className="mt-4 font-display text-lg font-bold text-ink-950">
              Your cart is empty
            </h3>
            <p className="mt-1.5 max-w-xs text-sm text-ink-500">
              Explore local kitchens and add your favourite dishes to get started.
            </p>
            <Button
              variant="outline"
              size="sm"
              className="mt-6"
              onClick={() => {
                closeDrawer();
                navigate('/#restaurants');
              }}
            >
              Browse restaurants
            </Button>
          </div>
        ) : (
          <>
            {/* Restaurant bar */}
            <div className="flex items-center justify-between border-b border-cream-100 bg-cream-50/80 px-5 py-3">
              <Link
                to={`/restaurants/${cart.restaurantId}`}
                onClick={closeDrawer}
                className="flex min-w-0 items-center gap-2 text-sm font-bold text-ink-950 transition hover:text-tomato-600"
              >
                <Store className="h-4 w-4 shrink-0 text-tomato-500" />
                <span className="truncate">{cart.restaurantName}</span>
              </Link>
              <button
                type="button"
                onClick={clearCart}
                className="inline-flex shrink-0 cursor-pointer items-center gap-1 text-xs font-semibold text-ink-500 transition hover:text-tomato-600"
              >
                <Trash2 className="h-3.5 w-3.5" />
                Clear
              </button>
            </div>

            {/* Line items */}
            <div className="flex-1 overflow-y-auto px-5 py-4">
              <ul className="divide-y divide-cream-100">
                {cart.items.map((item) => (
                  <li key={item.menuItemId} className="py-3.5 first:pt-0">
                    <div className="flex items-start justify-between gap-3">
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <VegBadge isVeg={item.isVeg} />
                          <p className="truncate text-sm font-bold text-ink-950">{item.name}</p>
                        </div>
                        <p className="mt-1 text-xs text-ink-500">
                          {formatMoney(item.displayUnitPrice, cart.currency)} each
                        </p>
                      </div>
                      <button
                        type="button"
                        onClick={() => removeItem(item.menuItemId)}
                        aria-label={`Remove ${item.name}`}
                        className="rounded-lg p-1 text-ink-400 transition hover:bg-cream-100 hover:text-tomato-600"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>

                    <div className="mt-2.5 flex items-center justify-between">
                      <div className="inline-flex items-center rounded-xl border border-ink-200 bg-white">
                        <button
                          type="button"
                          onClick={() => decrementItem(item.menuItemId)}
                          aria-label={`Decrease quantity of ${item.name}`}
                          className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-l-xl text-ink-700 transition hover:bg-cream-100"
                        >
                          <Minus className="h-3.5 w-3.5" />
                        </button>
                        <span className="min-w-[2rem] text-center text-sm font-bold text-ink-950">
                          {item.quantity}
                        </span>
                        <button
                          type="button"
                          disabled={item.quantity >= MAX_ITEM_QTY}
                          onClick={() => incrementItem(item.menuItemId)}
                          aria-label={`Increase quantity of ${item.name}`}
                          className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-r-xl text-ink-700 transition hover:bg-cream-100 disabled:cursor-not-allowed disabled:opacity-40"
                        >
                          <Plus className="h-3.5 w-3.5" />
                        </button>
                      </div>

                      <p className="font-display text-sm font-extrabold text-ink-900">
                        {formatMoney(item.displayUnitPrice * item.quantity, cart.currency)}
                      </p>
                    </div>
                  </li>
                ))}
              </ul>
            </div>

            {/* Footer */}
            <div className="border-t border-cream-200 bg-cream-50/70 px-5 py-4">
              <div className="flex items-baseline justify-between">
                <span className="text-sm font-semibold text-ink-700">Estimated subtotal</span>
                <span className="font-display text-lg font-extrabold text-ink-950">
                  {formatMoney(estimatedSubtotal, cart.currency)}
                </span>
              </div>
              <p className="mt-1 text-[11px] leading-relaxed text-ink-500">
                Preview from current menu prices. Your final total is always confirmed at checkout
                from live restaurant pricing.
              </p>

              <Button
                className="mt-4 w-full"
                size="lg"
                onClick={handleProceedToCheckout}
                rightIcon={<ArrowRight className="h-4 w-4" />}
              >
                Proceed to checkout
              </Button>
            </div>
          </>
        )}
      </aside>
    </div>
  );
}
