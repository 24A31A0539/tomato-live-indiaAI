import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Pencil,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  UtensilsCrossed,
  X,
} from 'lucide-react';
import { useEffect, useMemo, useState, type FormEvent } from 'react';
import {
  createOwnerMenuItem,
  deleteOwnerMenuItem,
  listOwnerMenuItems,
  updateOwnerMenuItem,
  updateOwnerMenuItemAvailability,
} from '../../api/restaurantOwner';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import { formatMoney, getInitials, getSurfaceTone, isSafeImageUrl } from '../../lib/format';
import type { MenuItemRequest, MenuItemResponse } from '../../types/api';
import { Button } from '../ui/Button';
import { Input } from '../ui/Input';
import { StatusBanner } from '../ui/StatusBanner';
import { VegBadge } from '../ui/VegBadge';

interface MenuFormState {
  name: string;
  description: string;
  category: string;
  price: string;
  currency: string;
  imageUrl: string;
  isVeg: boolean;
  isAvailable: boolean;
}

const EMPTY_FORM: MenuFormState = {
  name: '',
  description: '',
  category: '',
  price: '',
  currency: 'INR',
  imageUrl: '',
  isVeg: false,
  isAvailable: true,
};

function formFromItem(item: MenuItemResponse): MenuFormState {
  return {
    name: item.name,
    description: item.description ?? '',
    category: item.category ?? '',
    price: String(item.price),
    currency: item.currency || 'INR',
    imageUrl: item.imageUrl ?? '',
    isVeg: item.isVeg,
    isAvailable: item.isAvailable,
  };
}

function validateMenuForm(form: MenuFormState): Record<string, string> {
  const errors: Record<string, string> = {};
  const trimmedName = form.name.trim();
  if (!trimmedName) {
    errors.name = 'Dish name is required.';
  } else if (trimmedName.length > 150) {
    errors.name = 'Dish name must be 150 characters or fewer.';
  }

  if (form.description.trim().length > 500) {
    errors.description = 'Description must be 500 characters or fewer.';
  }

  if (form.category.trim().length > 80) {
    errors.category = 'Category must be 80 characters or fewer.';
  }

  const trimmedPrice = form.price.trim();
  const parsedPrice = Number(trimmedPrice);
  if (!trimmedPrice || Number.isNaN(parsedPrice)) {
    errors.price = 'Enter a valid price.';
  } else if (parsedPrice < 0) {
    errors.price = 'Price cannot be negative.';
  } else if (!/^\d{1,8}(\.\d{1,2})?$/.test(trimmedPrice)) {
    errors.price = 'Use up to 8 digits and at most 2 decimal places.';
  }

  const trimmedCurrency = form.currency.trim();
  if (trimmedCurrency && !/^[A-Za-z]{3}$/.test(trimmedCurrency)) {
    errors.currency = 'Use a 3-letter currency code (for example, INR).';
  }

  const trimmedImage = form.imageUrl.trim();
  if (trimmedImage.length > 500) {
    errors.imageUrl = 'Image link must be 500 characters or fewer.';
  } else if (trimmedImage && !isSafeImageUrl(trimmedImage)) {
    errors.imageUrl = 'Enter a valid http(s) image link or relative path.';
  }

  return errors;
}

interface RestaurantMenuTabProps {
  isEnabled: boolean;
  refreshTick: number;
}

export function RestaurantMenuTab({ isEnabled, refreshTick }: RestaurantMenuTabProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [search, setSearch] = useState('');
  const [categoryFilter, setCategoryFilter] = useState<string>('ALL');
  const [dietFilter, setDietFilter] = useState<'ALL' | 'VEG' | 'NON_VEG'>('ALL');
  const [availabilityFilter, setAvailabilityFilter] = useState<'ALL' | 'AVAILABLE' | 'UNAVAILABLE'>(
    'ALL'
  );

  const [modalOpen, setModalOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<MenuItemResponse | null>(null);
  const [form, setForm] = useState<MenuFormState>(EMPTY_FORM);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);

  const [deletingItem, setDeletingItem] = useState<MenuItemResponse | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [togglingId, setTogglingId] = useState<string | null>(null);

  useEffect(() => {
    if (refreshTick > 0) {
      void queryClient.invalidateQueries({ queryKey: ['restaurant', 'menu'] });
    }
  }, [refreshTick, queryClient]);

  useEffect(() => {
    if (!modalOpen && !deletingItem) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setModalOpen(false);
        setDeletingItem(null);
        setFormError(null);
        setDeleteError(null);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [modalOpen, deletingItem]);

  const menuQuery = useQuery({
    queryKey: ['restaurant', 'menu'],
    queryFn: ({ signal }) => listOwnerMenuItems(signal),
    enabled: isEnabled,
  });

  const allItems = menuQuery.data ?? [];

  const categories = useMemo(() => {
    const set = new Set<string>();
    for (const item of allItems) {
      if (item.category && item.category.trim()) {
        set.add(item.category.trim());
      }
    }
    return Array.from(set).sort((a, b) => a.localeCompare(b));
  }, [allItems]);

  const filteredItems = useMemo(() => {
    const needle = search.trim().toLowerCase();
    return allItems.filter((item) => {
      if (categoryFilter !== 'ALL') {
        const itemCat = item.category?.trim() || '__UNCATEGORIZED__';
        if (itemCat !== categoryFilter) return false;
      }
      if (dietFilter === 'VEG' && !item.isVeg) return false;
      if (dietFilter === 'NON_VEG' && item.isVeg) return false;
      if (availabilityFilter === 'AVAILABLE' && !item.isAvailable) return false;
      if (availabilityFilter === 'UNAVAILABLE' && item.isAvailable) return false;
      if (needle) {
        const haystack = `${item.name} ${item.description ?? ''} ${item.category ?? ''}`.toLowerCase();
        if (!haystack.includes(needle)) return false;
      }
      return true;
    });
  }, [allItems, search, categoryFilter, dietFilter, availabilityFilter]);

  const groupedItems = useMemo(() => {
    const groups = new Map<string, MenuItemResponse[]>();
    for (const item of filteredItems) {
      const label = item.category?.trim() || 'Other dishes';
      const existing = groups.get(label);
      if (existing) {
        existing.push(item);
      } else {
        groups.set(label, [item]);
      }
    }
    return Array.from(groups.entries()).sort(([a], [b]) => {
      if (a === 'Other dishes') return 1;
      if (b === 'Other dishes') return -1;
      return a.localeCompare(b);
    });
  }, [filteredItems]);

  const saveMutation = useMutation({
    mutationFn: ({ id, payload }: { id: string | null; payload: MenuItemRequest }) =>
      id ? updateOwnerMenuItem(id, payload) : createOwnerMenuItem(payload),
    onSuccess: (saved, variables) => {
      void queryClient.invalidateQueries({ queryKey: ['restaurant', 'menu'] });
      setModalOpen(false);
      setEditingItem(null);
      setForm(EMPTY_FORM);
      setFieldErrors({});
      setFormError(null);
      notify(
        'success',
        variables.id ? 'Dish updated' : 'Dish added',
        `${saved.name} is now saved on your menu.`
      );
    },
    onError: (err) => {
      if (err instanceof ApiClientError) {
        if (err.details) {
          setFieldErrors(err.details);
        }
        if (err.code === 'DUPLICATE_MENU_ITEM') {
          setFieldErrors((prev) => ({
            ...prev,
            name: 'A dish with this name already exists on your menu.',
          }));
        }
        setFormError(err.message);
      } else {
        setFormError('Could not save this dish. Please try again.');
      }
    },
  });

  const availabilityMutation = useMutation({
    mutationFn: ({ itemId, isAvailable }: { itemId: string; isAvailable: boolean }) =>
      updateOwnerMenuItemAvailability(itemId, { isAvailable }),
    onMutate: ({ itemId }) => {
      setTogglingId(itemId);
    },
    onSuccess: (updated) => {
      queryClient.setQueryData<MenuItemResponse[]>(['restaurant', 'menu'], (prev) =>
        prev ? prev.map((item) => (item.id === updated.id ? updated : item)) : [updated]
      );
      notify(
        'info',
        updated.isAvailable ? 'Dish marked available' : 'Dish marked unavailable',
        `${updated.name} ${updated.isAvailable ? 'can now be ordered.' : 'is paused for customers.'}`
      );
    },
    onError: (err) => {
      notify(
        'error',
        'Availability update failed',
        err instanceof ApiClientError ? err.message : 'Please try again.'
      );
    },
    onSettled: () => {
      setTogglingId(null);
    },
  });

  const deleteMutation = useMutation({
    mutationFn: (itemId: string) => deleteOwnerMenuItem(itemId),
    onSuccess: () => {
      const removedName = deletingItem?.name ?? 'Dish';
      void queryClient.invalidateQueries({ queryKey: ['restaurant', 'menu'] });
      setDeletingItem(null);
      setDeleteError(null);
      notify('success', 'Dish deleted', `${removedName} has been removed from your menu.`);
    },
    onError: (err) => {
      setDeleteError(
        err instanceof ApiClientError ? err.message : 'Could not delete this dish. Please try again.'
      );
    },
  });

  const openAddModal = () => {
    setEditingItem(null);
    setForm(EMPTY_FORM);
    setFieldErrors({});
    setFormError(null);
    setModalOpen(true);
  };

  const openEditModal = (item: MenuItemResponse) => {
    setEditingItem(item);
    setForm(formFromItem(item));
    setFieldErrors({});
    setFormError(null);
    setModalOpen(true);
  };

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (saveMutation.isPending) return;
    setFormError(null);

    const errors = validateMenuForm(form);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }
    setFieldErrors({});

    const payload: MenuItemRequest = {
      name: form.name.trim(),
      description: form.description.trim() || undefined,
      category: form.category.trim() || undefined,
      price: Number(form.price.trim()),
      currency: (form.currency.trim() || 'INR').toUpperCase(),
      imageUrl: form.imageUrl.trim() || undefined,
      isVeg: form.isVeg,
      isAvailable: form.isAvailable,
    };

    saveMutation.mutate({ id: editingItem?.id ?? null, payload });
  };

  const availableCount = allItems.filter((i) => i.isAvailable).length;
  const unavailableCount = allItems.length - availableCount;

  return (
    <div className="space-y-6">
      {/* Toolbar */}
      <div className="rounded-3xl border border-ink-200/80 bg-white p-5 shadow-[var(--shadow-soft)] sm:p-6">
        <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="font-display text-xl font-bold text-ink-950">Menu items</h2>
            <p className="mt-0.5 text-sm text-ink-500">
              {allItems.length} {allItems.length === 1 ? 'dish' : 'dishes'} total · {availableCount}{' '}
              available · {unavailableCount} paused
            </p>
          </div>
          <Button leftIcon={<Plus className="h-4 w-4" />} onClick={openAddModal}>
            Add Food Item
          </Button>
        </div>

        {/* Search & filters */}
        <div className="mt-5 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="sm:col-span-2 lg:col-span-1">
            <Input
              aria-label="Search menu items"
              placeholder="Search dishes or categories…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              leftIcon={<Search className="h-4 w-4" />}
            />
          </div>

          <select
            aria-label="Filter by category"
            value={categoryFilter}
            onChange={(e) => setCategoryFilter(e.target.value)}
            className="h-11 cursor-pointer rounded-xl border border-ink-200 bg-white px-3.5 text-sm text-ink-800 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
          >
            <option value="ALL">All categories</option>
            {categories.map((cat) => (
              <option key={cat} value={cat}>
                {cat}
              </option>
            ))}
            {allItems.some((i) => !i.category?.trim()) && (
              <option value="__UNCATEGORIZED__">Other dishes</option>
            )}
          </select>

          <select
            aria-label="Filter by dietary type"
            value={dietFilter}
            onChange={(e) => setDietFilter(e.target.value as 'ALL' | 'VEG' | 'NON_VEG')}
            className="h-11 cursor-pointer rounded-xl border border-ink-200 bg-white px-3.5 text-sm text-ink-800 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
          >
            <option value="ALL">Veg &amp; Non-veg</option>
            <option value="VEG">Vegetarian only</option>
            <option value="NON_VEG">Non-veg only</option>
          </select>

          <select
            aria-label="Filter by availability"
            value={availabilityFilter}
            onChange={(e) =>
              setAvailabilityFilter(e.target.value as 'ALL' | 'AVAILABLE' | 'UNAVAILABLE')
            }
            className="h-11 cursor-pointer rounded-xl border border-ink-200 bg-white px-3.5 text-sm text-ink-800 focus:border-tomato-500 focus:outline-none focus:ring-2 focus:ring-tomato-500/20"
          >
            <option value="ALL">All availability</option>
            <option value="AVAILABLE">Available</option>
            <option value="UNAVAILABLE">Unavailable</option>
          </select>
        </div>
      </div>

      {/* Loading */}
      {menuQuery.isLoading && (
        <div className="space-y-3">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="h-24 animate-pulse rounded-2xl bg-cream-200/60" />
          ))}
        </div>
      )}

      {/* Error */}
      {menuQuery.isError && !menuQuery.isLoading && (
        <div className="rounded-3xl border border-ink-200/80 bg-white p-10 text-center shadow-[var(--shadow-soft)]">
          <p className="font-display text-lg font-bold text-ink-950">Could not load your menu</p>
          <p className="mx-auto mt-1.5 max-w-md text-sm text-ink-500">
            {menuQuery.error instanceof ApiClientError
              ? menuQuery.error.message
              : 'Please check your connection and try again.'}
          </p>
          <Button
            variant="outline"
            size="sm"
            className="mt-4"
            leftIcon={<RefreshCw className="h-4 w-4" />}
            onClick={() => void menuQuery.refetch()}
          >
            Try again
          </Button>
        </div>
      )}

      {/* Empty menu */}
      {!menuQuery.isLoading && !menuQuery.isError && allItems.length === 0 && (
        <div className="rounded-3xl border border-dashed border-ink-300 bg-white px-6 py-16 text-center">
          <div className="mx-auto flex h-14 w-14 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
            <UtensilsCrossed className="h-7 w-7" />
          </div>
          <h3 className="mt-4 font-display text-lg font-bold text-ink-950">Your menu is empty</h3>
          <p className="mx-auto mt-1 max-w-sm text-sm text-ink-500">
            Add your first dish so customers can browse and place orders from your restaurant.
          </p>
          <Button className="mt-5" leftIcon={<Plus className="h-4 w-4" />} onClick={openAddModal}>
            Add Food Item
          </Button>
        </div>
      )}

      {/* Empty filtered result */}
      {!menuQuery.isLoading &&
        !menuQuery.isError &&
        allItems.length > 0 &&
        filteredItems.length === 0 && (
          <div className="rounded-3xl border border-ink-200/80 bg-white px-6 py-14 text-center shadow-[var(--shadow-soft)]">
            <Search className="mx-auto h-8 w-8 text-ink-300" />
            <h3 className="mt-3 font-display text-lg font-bold text-ink-950">
              No dishes match your filters
            </h3>
            <Button
              variant="outline"
              size="sm"
              className="mt-4"
              onClick={() => {
                setSearch('');
                setCategoryFilter('ALL');
                setDietFilter('ALL');
                setAvailabilityFilter('ALL');
              }}
            >
              Clear filters
            </Button>
          </div>
        )}

      {/* Category-grouped list */}
      {!menuQuery.isLoading && !menuQuery.isError && groupedItems.length > 0 && (
        <div className="space-y-6">
          {groupedItems.map(([category, items]) => (
            <section
              key={category}
              className="overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)]"
            >
              <div className="flex items-center justify-between border-b border-cream-200 bg-cream-50/70 px-5 py-3.5 sm:px-6">
                <h3 className="font-display text-base font-bold text-ink-950">{category}</h3>
                <span className="text-xs font-semibold text-ink-500">
                  {items.length} {items.length === 1 ? 'item' : 'items'}
                </span>
              </div>

              <div className="divide-y divide-cream-100">
                {items.map((item) => {
                  const hasValidImage = isSafeImageUrl(item.imageUrl);
                  const isToggling = togglingId === item.id;

                  return (
                    <div
                      key={item.id}
                      className={`flex flex-col gap-4 p-4 sm:flex-row sm:items-center sm:justify-between sm:p-5 ${
                        !item.isAvailable ? 'bg-cream-50/60' : ''
                      }`}
                    >
                      <div className="flex min-w-0 items-start gap-4">
                        {hasValidImage ? (
                          <img
                            src={item.imageUrl!}
                            alt={item.name}
                            className={`h-16 w-16 shrink-0 rounded-2xl object-cover ${
                              !item.isAvailable ? 'opacity-60 grayscale' : ''
                            }`}
                          />
                        ) : (
                          <div
                            className={`flex h-16 w-16 shrink-0 items-center justify-center rounded-2xl bg-gradient-to-br font-display text-sm font-extrabold ${getSurfaceTone(
                              item.name
                            )} ${!item.isAvailable ? 'opacity-60' : ''}`}
                          >
                            {getInitials(item.name)}
                          </div>
                        )}

                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-2">
                            <VegBadge isVeg={item.isVeg} />
                            <h4 className="font-display text-base font-bold text-ink-950">
                              {item.name}
                            </h4>
                            {!item.isAvailable && (
                              <span className="rounded-full bg-cream-200 px-2 py-0.5 text-[11px] font-semibold text-ink-600">
                                Paused
                              </span>
                            )}
                          </div>
                          {item.description && (
                            <p className="mt-1 line-clamp-2 text-xs leading-relaxed text-ink-500">
                              {item.description}
                            </p>
                          )}
                          <p className="mt-1.5 font-display text-sm font-extrabold tabular-nums text-ink-900">
                            {formatMoney(item.price, item.currency)}
                          </p>
                        </div>
                      </div>

                      <div className="flex flex-wrap items-center gap-2 sm:shrink-0 sm:justify-end">
                        <button
                          type="button"
                          disabled={isToggling}
                          onClick={() =>
                            availabilityMutation.mutate({
                              itemId: item.id,
                              isAvailable: !item.isAvailable,
                            })
                          }
                          className={`inline-flex h-9 cursor-pointer items-center gap-2 rounded-xl border px-3 text-xs font-semibold transition disabled:cursor-not-allowed disabled:opacity-60 ${
                            item.isAvailable
                              ? 'border-herb-100 bg-herb-50 text-herb-700 hover:bg-herb-100'
                              : 'border-ink-200 bg-white text-ink-600 hover:border-ink-400'
                          }`}
                        >
                          <span
                            className={`h-2 w-2 rounded-full ${
                              item.isAvailable ? 'bg-herb-600' : 'bg-ink-400'
                            }`}
                          />
                          {isToggling
                            ? 'Saving…'
                            : item.isAvailable
                              ? 'Available'
                              : 'Unavailable'}
                        </button>

                        <Button
                          size="sm"
                          variant="outline"
                          leftIcon={<Pencil className="h-3.5 w-3.5" />}
                          onClick={() => openEditModal(item)}
                        >
                          Edit
                        </Button>

                        <Button
                          size="sm"
                          variant="danger"
                          aria-label={`Delete ${item.name}`}
                          onClick={() => {
                            setDeleteError(null);
                            setDeletingItem(item);
                          }}
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </Button>
                      </div>
                    </div>
                  );
                })}
              </div>
            </section>
          ))}
        </div>
      )}

      {/* Add / Edit modal */}
      {modalOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-ink-950/60 p-4 backdrop-blur-xs"
          onClick={() => {
            if (!saveMutation.isPending) {
              setModalOpen(false);
              setFormError(null);
            }
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="menu-modal-title"
            className="max-h-[90vh] w-full max-w-xl overflow-y-auto rounded-3xl bg-white p-6 shadow-2xl sm:p-7"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-4 border-b border-cream-200 pb-4">
              <div>
                <h2 id="menu-modal-title" className="font-display text-xl font-bold text-ink-950">
                  {editingItem ? 'Edit Food Item' : 'Add Food Item'}
                </h2>
                <p className="mt-0.5 text-xs text-ink-500">
                  Prices are saved directly to your live restaurant menu.
                </p>
              </div>
              <button
                type="button"
                aria-label="Close dish form"
                disabled={saveMutation.isPending}
                onClick={() => {
                  setModalOpen(false);
                  setFormError(null);
                }}
                className="cursor-pointer rounded-xl p-2 text-ink-500 transition hover:bg-cream-100 hover:text-ink-900"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <form onSubmit={handleSubmit} className="mt-5 space-y-4" noValidate>
              {formError && (
                <StatusBanner tone="error" title="Could not save dish">
                  {formError}
                </StatusBanner>
              )}

              <Input
                label="Food name"
                name="name"
                required
                maxLength={150}
                placeholder="e.g. Paneer Butter Masala"
                value={form.name}
                error={fieldErrors.name}
                onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))}
              />

              <div>
                <label
                  htmlFor="menu-description"
                  className="mb-1.5 block text-sm font-semibold text-ink-900"
                >
                  Description <span className="font-normal text-ink-400">(optional)</span>
                </label>
                <textarea
                  id="menu-description"
                  rows={3}
                  maxLength={500}
                  placeholder="Describe ingredients, portion size, or spice level."
                  value={form.description}
                  onChange={(e) => setForm((f) => ({ ...f, description: e.target.value }))}
                  className={`w-full rounded-xl border bg-white px-3.5 py-2.5 text-sm text-ink-950 placeholder:text-ink-400 focus:outline-none focus:ring-2 focus:ring-tomato-500/20 ${
                    fieldErrors.description
                      ? 'border-tomato-500 focus:border-tomato-600'
                      : 'border-ink-200 hover:border-ink-400/70 focus:border-tomato-500'
                  }`}
                />
                {fieldErrors.description && (
                  <p className="mt-1 text-xs font-medium text-tomato-600">
                    {fieldErrors.description}
                  </p>
                )}
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <div>
                  <Input
                    label="Category"
                    name="category"
                    list="menu-category-suggestions"
                    maxLength={80}
                    placeholder="e.g. Mains, Starters"
                    value={form.category}
                    error={fieldErrors.category}
                    onChange={(e) => setForm((f) => ({ ...f, category: e.target.value }))}
                  />
                  <datalist id="menu-category-suggestions">
                    {categories.map((cat) => (
                      <option key={cat} value={cat} />
                    ))}
                  </datalist>
                </div>

                <div className="grid grid-cols-3 gap-2">
                  <div className="col-span-2">
                    <Input
                      label="Price (INR)"
                      name="price"
                      required
                      inputMode="decimal"
                      placeholder="249.00"
                      value={form.price}
                      error={fieldErrors.price}
                      onChange={(e) => setForm((f) => ({ ...f, price: e.target.value }))}
                    />
                  </div>
                  <div>
                    <Input
                      label="Currency"
                      name="currency"
                      maxLength={3}
                      placeholder="INR"
                      value={form.currency}
                      error={fieldErrors.currency}
                      onChange={(e) =>
                        setForm((f) => ({ ...f, currency: e.target.value.toUpperCase() }))
                      }
                    />
                  </div>
                </div>
              </div>

              <Input
                label="Image URL"
                name="imageUrl"
                maxLength={500}
                placeholder="https://example.com/dish.jpg"
                hint="Optional direct link to a dish photo."
                value={form.imageUrl}
                error={fieldErrors.imageUrl}
                onChange={(e) => setForm((f) => ({ ...f, imageUrl: e.target.value }))}
              />

              <div className="flex flex-wrap gap-5 rounded-2xl border border-cream-200 bg-cream-50/70 p-4">
                <label className="flex cursor-pointer items-center gap-2.5 text-sm font-semibold text-ink-800">
                  <input
                    type="checkbox"
                    checked={form.isVeg}
                    onChange={(e) => setForm((f) => ({ ...f, isVeg: e.target.checked }))}
                    className="h-4 w-4 rounded border-ink-300 text-herb-600 focus:ring-herb-500"
                  />
                  Vegetarian dish
                </label>

                <label className="flex cursor-pointer items-center gap-2.5 text-sm font-semibold text-ink-800">
                  <input
                    type="checkbox"
                    checked={form.isAvailable}
                    onChange={(e) => setForm((f) => ({ ...f, isAvailable: e.target.checked }))}
                    className="h-4 w-4 rounded border-ink-300 text-tomato-500 focus:ring-tomato-500"
                  />
                  Available for ordering
                </label>
              </div>

              <div className="flex items-center justify-end gap-3 border-t border-cream-200 pt-4">
                <Button
                  variant="outline"
                  disabled={saveMutation.isPending}
                  onClick={() => {
                    setModalOpen(false);
                    setFormError(null);
                  }}
                >
                  Cancel
                </Button>
                <Button type="submit" isLoading={saveMutation.isPending}>
                  {editingItem ? 'Save changes' : 'Add Food Item'}
                </Button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Hard-delete confirmation modal */}
      {deletingItem && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-ink-950/60 p-4 backdrop-blur-xs"
          onClick={() => {
            if (!deleteMutation.isPending) {
              setDeletingItem(null);
              setDeleteError(null);
            }
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="delete-dish-title"
            className="w-full max-w-md rounded-3xl bg-white p-6 shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <h2 id="delete-dish-title" className="font-display text-xl font-bold text-ink-950">
              Delete &ldquo;{deletingItem.name}&rdquo;?
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-ink-600">
              This removes the dish from your menu permanently. Previously placed orders will keep
              their saved item name and price. If you just ran out temporarily, mark it unavailable
              instead.
            </p>

            {deleteError && (
              <StatusBanner tone="error" className="mt-4">
                {deleteError}
              </StatusBanner>
            )}

            <div className="mt-6 flex items-center justify-end gap-3">
              <Button
                variant="outline"
                disabled={deleteMutation.isPending}
                onClick={() => {
                  setDeletingItem(null);
                  setDeleteError(null);
                }}
              >
                Keep dish
              </Button>
              <Button
                variant="danger"
                isLoading={deleteMutation.isPending}
                onClick={() => deleteMutation.mutate(deletingItem.id)}
              >
                Delete permanently
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
