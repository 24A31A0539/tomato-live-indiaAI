import { AlertTriangle, X } from 'lucide-react';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { Button } from '../components/ui/Button';
import type { MenuItemResponse, RestaurantResponse } from '../types/api';

export const MIN_ITEM_QTY = 1;
export const MAX_ITEM_QTY = 100;
const CART_STORAGE_KEY = 'tomato_live_cart';

export interface CartItem {
  menuItemId: string;
  name: string;
  displayUnitPrice: number;
  isVeg: boolean;
  imageUrl: string | null;
  quantity: number;
}

export interface CartState {
  restaurantId: string;
  restaurantName: string;
  currency: string;
  items: CartItem[];
}

interface PendingSwitch {
  restaurant: Pick<RestaurantResponse, 'id' | 'restaurantName' | 'open'>;
  item: MenuItemResponse;
}

export type AddItemOutcome = 'added' | 'prompted_switch' | 'blocked';

interface CartContextValue {
  cart: CartState | null;
  itemCount: number;
  estimatedSubtotal: number;
  isDrawerOpen: boolean;
  openDrawer: () => void;
  closeDrawer: () => void;
  getItemQuantity: (menuItemId: string) => number;
  addItem: (
    restaurant: Pick<RestaurantResponse, 'id' | 'restaurantName' | 'open'>,
    item: MenuItemResponse
  ) => AddItemOutcome;
  incrementItem: (menuItemId: string) => void;
  decrementItem: (menuItemId: string) => void;
  setItemQuantity: (menuItemId: string, quantity: number) => void;
  removeItem: (menuItemId: string) => void;
  clearCart: () => void;
}

const CartContext = createContext<CartContextValue | null>(null);

function readStoredCart(): CartState | null {
  try {
    const raw = window.sessionStorage.getItem(CART_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<CartState>;
    if (
      !parsed ||
      typeof parsed.restaurantId !== 'string' ||
      typeof parsed.restaurantName !== 'string' ||
      typeof parsed.currency !== 'string' ||
      !Array.isArray(parsed.items) ||
      parsed.items.length === 0
    ) {
      return null;
    }
    const validItems = parsed.items
      .filter(
        (item): item is CartItem =>
          Boolean(item) &&
          typeof item.menuItemId === 'string' &&
          typeof item.name === 'string' &&
          typeof item.displayUnitPrice === 'number' &&
          Number.isFinite(item.displayUnitPrice) &&
          typeof item.quantity === 'number' &&
          Number.isInteger(item.quantity) &&
          item.quantity >= MIN_ITEM_QTY &&
          item.quantity <= MAX_ITEM_QTY
      )
      .map((item) => ({
        ...item,
        isVeg: Boolean(item.isVeg),
        imageUrl: typeof item.imageUrl === 'string' ? item.imageUrl : null,
      }));
    if (validItems.length === 0) return null;
    return {
      restaurantId: parsed.restaurantId,
      restaurantName: parsed.restaurantName,
      currency: parsed.currency,
      items: validItems,
    };
  } catch {
    return null;
  }
}

function writeStoredCart(cart: CartState | null): void {
  try {
    if (!cart || cart.items.length === 0) {
      window.sessionStorage.removeItem(CART_STORAGE_KEY);
    } else {
      window.sessionStorage.setItem(CART_STORAGE_KEY, JSON.stringify(cart));
    }
  } catch {
    // Ignore storage quota or privacy-mode errors
  }
}

function toCartItem(item: MenuItemResponse): CartItem {
  return {
    menuItemId: item.id,
    name: item.name,
    displayUnitPrice: item.price,
    isVeg: item.isVeg,
    imageUrl: item.imageUrl,
    quantity: 1,
  };
}

export function CartProvider({ children }: { children: ReactNode }) {
  const [cart, setCart] = useState<CartState | null>(readStoredCart);
  const [isDrawerOpen, setIsDrawerOpen] = useState(false);
  const [pendingSwitch, setPendingSwitch] = useState<PendingSwitch | null>(null);

  useEffect(() => {
    writeStoredCart(cart);
  }, [cart]);

  const openDrawer = useCallback(() => setIsDrawerOpen(true), []);
  const closeDrawer = useCallback(() => setIsDrawerOpen(false), []);

  const getItemQuantity = useCallback(
    (menuItemId: string): number => {
      return cart?.items.find((item) => item.menuItemId === menuItemId)?.quantity ?? 0;
    },
    [cart]
  );

  const addItem = useCallback(
    (
      restaurant: Pick<RestaurantResponse, 'id' | 'restaurantName' | 'open'>,
      item: MenuItemResponse
    ): AddItemOutcome => {
      if (!restaurant.open || !item.isAvailable) {
        return 'blocked';
      }

      if (cart && cart.items.length > 0 && cart.restaurantId !== restaurant.id) {
        setPendingSwitch({ restaurant, item });
        return 'prompted_switch';
      }

      if (cart && cart.items.length > 0 && cart.currency !== item.currency) {
        return 'blocked';
      }

      setCart((prev) => {
        if (!prev || prev.items.length === 0 || prev.restaurantId !== restaurant.id) {
          return {
            restaurantId: restaurant.id,
            restaurantName: restaurant.restaurantName,
            currency: item.currency,
            items: [toCartItem(item)],
          };
        }
        const idx = prev.items.findIndex((existing) => existing.menuItemId === item.id);
        if (idx === -1) {
          return {
            ...prev,
            restaurantName: restaurant.restaurantName,
            items: [...prev.items, toCartItem(item)],
          };
        }
        const existing = prev.items[idx];
        if (existing.quantity >= MAX_ITEM_QTY) {
          return prev;
        }
        const nextItems = [...prev.items];
        nextItems[idx] = {
          ...existing,
          name: item.name,
          displayUnitPrice: item.price,
          isVeg: item.isVeg,
          imageUrl: item.imageUrl,
          quantity: existing.quantity + 1,
        };
        return { ...prev, restaurantName: restaurant.restaurantName, items: nextItems };
      });
      return 'added';
    },
    [cart]
  );

  const setItemQuantity = useCallback((menuItemId: string, rawQuantity: number) => {
    setCart((prev) => {
      if (!prev) return null;
      const qty = Math.min(MAX_ITEM_QTY, Math.floor(rawQuantity));
      if (!Number.isFinite(qty) || qty < MIN_ITEM_QTY) {
        const remaining = prev.items.filter((item) => item.menuItemId !== menuItemId);
        return remaining.length > 0 ? { ...prev, items: remaining } : null;
      }
      return {
        ...prev,
        items: prev.items.map((item) =>
          item.menuItemId === menuItemId ? { ...item, quantity: qty } : item
        ),
      };
    });
  }, []);

  const incrementItem = useCallback((menuItemId: string) => {
    setCart((prev) => {
      if (!prev) return null;
      return {
        ...prev,
        items: prev.items.map((item) =>
          item.menuItemId === menuItemId && item.quantity < MAX_ITEM_QTY
            ? { ...item, quantity: item.quantity + 1 }
            : item
        ),
      };
    });
  }, []);

  const decrementItem = useCallback((menuItemId: string) => {
    setCart((prev) => {
      if (!prev) return null;
      const nextItems = prev.items
        .map((item) =>
          item.menuItemId === menuItemId ? { ...item, quantity: item.quantity - 1 } : item
        )
        .filter((item) => item.quantity >= MIN_ITEM_QTY);
      return nextItems.length > 0 ? { ...prev, items: nextItems } : null;
    });
  }, []);

  const removeItem = useCallback((menuItemId: string) => {
    setCart((prev) => {
      if (!prev) return null;
      const remaining = prev.items.filter((item) => item.menuItemId !== menuItemId);
      return remaining.length > 0 ? { ...prev, items: remaining } : null;
    });
  }, []);

  const clearCart = useCallback(() => {
    setCart(null);
  }, []);

  const confirmReplaceCart = useCallback(() => {
    if (!pendingSwitch) return;
    setCart({
      restaurantId: pendingSwitch.restaurant.id,
      restaurantName: pendingSwitch.restaurant.restaurantName,
      currency: pendingSwitch.item.currency,
      items: [toCartItem(pendingSwitch.item)],
    });
    setPendingSwitch(null);
  }, [pendingSwitch]);

  const cancelReplaceCart = useCallback(() => {
    setPendingSwitch(null);
  }, []);

  const itemCount = useMemo(
    () => cart?.items.reduce((sum, item) => sum + item.quantity, 0) ?? 0,
    [cart]
  );

  // Preview estimate only — backend computes the authoritative order total on POST /api/orders
  const estimatedSubtotal = useMemo(
    () =>
      cart?.items.reduce((sum, item) => sum + item.displayUnitPrice * item.quantity, 0) ?? 0,
    [cart]
  );

  const value = useMemo<CartContextValue>(
    () => ({
      cart,
      itemCount,
      estimatedSubtotal,
      isDrawerOpen,
      openDrawer,
      closeDrawer,
      getItemQuantity,
      addItem,
      incrementItem,
      decrementItem,
      setItemQuantity,
      removeItem,
      clearCart,
    }),
    [
      cart,
      itemCount,
      estimatedSubtotal,
      isDrawerOpen,
      openDrawer,
      closeDrawer,
      getItemQuantity,
      addItem,
      incrementItem,
      decrementItem,
      setItemQuantity,
      removeItem,
      clearCart,
    ]
  );

  return (
    <CartContext.Provider value={value}>
      {children}

      {/* Explicit single-restaurant replacement confirmation dialog */}
      {pendingSwitch && cart && (
        <div
          className="animate-fade-in fixed inset-0 z-[70] flex items-center justify-center bg-ink-950/55 p-4 backdrop-blur-[2px]"
          role="dialog"
          aria-modal="true"
          aria-labelledby="replace-cart-title"
          onClick={cancelReplaceCart}
        >
          <div
            className="animate-fade-up w-full max-w-md rounded-3xl bg-white p-6 shadow-[var(--shadow-float)] sm:p-7"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-3">
              <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-saffron-50 text-saffron-500">
                <AlertTriangle className="h-5 w-5" />
              </span>
              <button
                type="button"
                onClick={cancelReplaceCart}
                aria-label="Cancel replacing cart"
                className="rounded-xl p-1.5 text-ink-400 transition hover:bg-cream-100 hover:text-ink-700"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <h2
              id="replace-cart-title"
              className="mt-4 font-display text-xl font-extrabold text-ink-950"
            >
              Start a new cart?
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              Your cart currently has items from <strong>{cart.restaurantName}</strong>. Orders can
              only include dishes from one restaurant at a time. Replace your cart with{' '}
              <strong>{pendingSwitch.item.name}</strong> from{' '}
              <strong>{pendingSwitch.restaurant.restaurantName}</strong>?
            </p>

            <div className="mt-6 flex flex-col-reverse gap-2.5 sm:flex-row sm:justify-end">
              <Button variant="outline" onClick={cancelReplaceCart}>
                Keep current cart
              </Button>
              <Button onClick={confirmReplaceCart}>Replace cart</Button>
            </div>
          </div>
        </div>
      )}
    </CartContext.Provider>
  );
}

export function useCart(): CartContextValue {
  const ctx = useContext(CartContext);
  if (!ctx) {
    throw new Error('useCart must be used inside CartProvider');
  }
  return ctx;
}
