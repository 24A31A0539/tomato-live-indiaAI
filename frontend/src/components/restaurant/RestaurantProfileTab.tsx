import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MapPin, Phone, RotateCcw, Save, Store } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import {
  updateOwnerRestaurantOpen,
  updateOwnerRestaurantProfile,
} from '../../api/restaurantOwner';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import { formatDateTime } from '../../lib/format';
import type { RestaurantResponse, UpdateRestaurantProfileRequest } from '../../types/api';
import { Button } from '../ui/Button';
import { Input } from '../ui/Input';
import { StatusBanner } from '../ui/StatusBanner';

interface ProfileFormState {
  restaurantName: string;
  description: string;
  contactPhone: string;
  addressLine: string;
  latitude: string;
  longitude: string;
  open: boolean;
}

function toFormState(profile: RestaurantResponse): ProfileFormState {
  return {
    restaurantName: profile.restaurantName,
    description: profile.description ?? '',
    contactPhone: profile.contactPhone ?? '',
    addressLine: profile.addressLine ?? '',
    latitude: profile.latitude !== null ? String(profile.latitude) : '',
    longitude: profile.longitude !== null ? String(profile.longitude) : '',
    open: profile.open,
  };
}

function validateProfile(form: ProfileFormState): Record<string, string> {
  const errors: Record<string, string> = {};
  const name = form.restaurantName.trim();
  if (!name) {
    errors.restaurantName = 'Restaurant name is required.';
  } else if (name.length > 150) {
    errors.restaurantName = 'Restaurant name must be 150 characters or fewer.';
  }

  if (form.description.trim().length > 500) {
    errors.description = 'Description must be 500 characters or fewer.';
  }

  if (form.contactPhone.trim().length > 30) {
    errors.contactPhone = 'Contact phone must be 30 characters or fewer.';
  }

  const address = form.addressLine.trim();
  if (!address) {
    errors.addressLine = 'Address is required.';
  } else if (address.length > 500) {
    errors.addressLine = 'Address must be 500 characters or fewer.';
  }

  const lat = Number(form.latitude.trim());
  if (!form.latitude.trim() || Number.isNaN(lat) || lat < -90 || lat > 90) {
    errors.latitude = 'Enter a valid latitude between -90 and 90.';
  }

  const lng = Number(form.longitude.trim());
  if (!form.longitude.trim() || Number.isNaN(lng) || lng < -180 || lng > 180) {
    errors.longitude = 'Enter a valid longitude between -180 and 180.';
  }

  return errors;
}

interface RestaurantProfileTabProps {
  profile: RestaurantResponse;
}

export function RestaurantProfileTab({ profile }: RestaurantProfileTabProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [form, setForm] = useState<ProfileFormState>(() => toFormState(profile));
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);

  useEffect(() => {
    setForm(toFormState(profile));
  }, [profile]);

  const isDirty =
    form.restaurantName !== profile.restaurantName ||
    form.description !== (profile.description ?? '') ||
    form.contactPhone !== (profile.contactPhone ?? '') ||
    form.addressLine !== (profile.addressLine ?? '') ||
    form.latitude !== (profile.latitude !== null ? String(profile.latitude) : '') ||
    form.longitude !== (profile.longitude !== null ? String(profile.longitude) : '') ||
    form.open !== profile.open;

  const saveMutation = useMutation({
    mutationFn: (payload: UpdateRestaurantProfileRequest) => updateOwnerRestaurantProfile(payload),
    onSuccess: (updated) => {
      queryClient.setQueryData(['restaurant', 'profile'], updated);
      setForm(toFormState(updated));
      setFieldErrors({});
      setFormError(null);
      notify('success', 'Store profile saved', 'Your updated details are now live.');
    },
    onError: (err) => {
      if (err instanceof ApiClientError) {
        if (err.details) setFieldErrors(err.details);
        setFormError(err.message);
      } else {
        setFormError('Could not save your store details. Please try again.');
      }
    },
  });

  const openMutation = useMutation({
    mutationFn: (open: boolean) => updateOwnerRestaurantOpen({ open }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['restaurant', 'profile'], updated);
      setForm((prev) => ({ ...prev, open: updated.open }));
      notify(
        updated.open ? 'success' : 'info',
        updated.open ? 'Restaurant is now open' : 'Restaurant is now closed',
        updated.open
          ? 'Customers can browse your menu and place new orders.'
          : 'New orders are paused until you reopen.'
      );
    },
    onError: (err) => {
      notify(
        'error',
        'Status update failed',
        err instanceof ApiClientError ? err.message : 'Please try again.'
      );
    },
  });

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (saveMutation.isPending) return;
    setFormError(null);

    const errors = validateProfile(form);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }
    setFieldErrors({});

    saveMutation.mutate({
      restaurantName: form.restaurantName.trim(),
      description: form.description.trim() || undefined,
      contactPhone: form.contactPhone.trim() || undefined,
      addressLine: form.addressLine.trim(),
      latitude: Number(form.latitude.trim()),
      longitude: Number(form.longitude.trim()),
      open: form.open,
    });
  };

  return (
    <div className="grid gap-6 lg:grid-cols-3">
      {/* Live status card */}
      <div className="space-y-4 lg:col-span-1">
        <div className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)]">
          <div className="flex items-center gap-3">
            <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-tomato-50 text-tomato-500">
              <Store className="h-6 w-6" />
            </div>
            <div className="min-w-0">
              <h2 className="truncate font-display text-lg font-bold text-ink-950">
                {profile.restaurantName}
              </h2>
              <p className="text-xs text-ink-500">
                {profile.open ? 'Currently accepting orders' : 'Temporarily closed'}
              </p>
            </div>
          </div>

          <div className="mt-5 rounded-2xl border border-cream-200 bg-cream-50/70 p-4">
            <div className="flex items-center justify-between gap-3">
              <div>
                <p className="text-sm font-bold text-ink-950">Storefront status</p>
                <p className="mt-0.5 text-xs text-ink-500">
                  Switch closed anytime to pause new orders.
                </p>
              </div>
              <span
                className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-semibold ${
                  profile.open
                    ? 'bg-herb-50 text-herb-700'
                    : 'bg-cream-200 text-ink-700'
                }`}
              >
                <span
                  className={`h-2 w-2 rounded-full ${
                    profile.open ? 'bg-herb-600' : 'bg-ink-400'
                  }`}
                />
                {profile.open ? 'Open' : 'Closed'}
              </span>
            </div>

            <Button
              size="sm"
              variant={profile.open ? 'outline' : 'primary'}
              className="mt-4 w-full"
              isLoading={openMutation.isPending}
              onClick={() => openMutation.mutate(!profile.open)}
            >
              {profile.open ? 'Close restaurant' : 'Open restaurant'}
            </Button>
          </div>

          <dl className="mt-5 space-y-2.5 border-t border-cream-200 pt-4 text-xs">
            <div className="flex items-center justify-between gap-2">
              <dt className="text-ink-500">Store ID</dt>
              <dd className="font-mono font-medium text-ink-800">
                {profile.id.slice(0, 8)}…{profile.id.slice(-4)}
              </dd>
            </div>
            <div className="flex items-center justify-between gap-2">
              <dt className="text-ink-500">Created</dt>
              <dd className="font-medium text-ink-800">{formatDateTime(profile.createdAt)}</dd>
            </div>
            <div className="flex items-center justify-between gap-2">
              <dt className="text-ink-500">Last updated</dt>
              <dd className="font-medium text-ink-800">{formatDateTime(profile.updatedAt)}</dd>
            </div>
          </dl>
        </div>
      </div>

      {/* Editable details form */}
      <form
        onSubmit={handleSubmit}
        noValidate
        className="rounded-3xl border border-ink-200/80 bg-white p-6 shadow-[var(--shadow-soft)] sm:p-7 lg:col-span-2"
      >
        <div className="border-b border-cream-200 pb-4">
          <h2 className="font-display text-xl font-bold text-ink-950">Restaurant details</h2>
          <p className="mt-0.5 text-sm text-ink-500">
            Keep your contact phone, description, and pickup address up to date for customers and
            delivery partners.
          </p>
        </div>

        <div className="mt-5 space-y-4">
          {formError && (
            <StatusBanner tone="error" title="Could not save details">
              {formError}
            </StatusBanner>
          )}

          <Input
            label="Restaurant name"
            name="restaurantName"
            required
            maxLength={150}
            value={form.restaurantName}
            error={fieldErrors.restaurantName}
            onChange={(e) => setForm((f) => ({ ...f, restaurantName: e.target.value }))}
          />

          <div>
            <label
              htmlFor="restaurant-description"
              className="mb-1.5 block text-sm font-semibold text-ink-900"
            >
              Description <span className="font-normal text-ink-400">(optional)</span>
            </label>
            <textarea
              id="restaurant-description"
              rows={3}
              maxLength={500}
              placeholder="Tell customers what your kitchen is known for."
              value={form.description}
              onChange={(e) => setForm((f) => ({ ...f, description: e.target.value }))}
              className={`w-full rounded-xl border bg-white px-3.5 py-2.5 text-sm text-ink-950 placeholder:text-ink-400 focus:outline-none focus:ring-2 focus:ring-tomato-500/20 ${
                fieldErrors.description
                  ? 'border-tomato-500 focus:border-tomato-600'
                  : 'border-ink-200 hover:border-ink-400/70 focus:border-tomato-500'
              }`}
            />
            {fieldErrors.description && (
              <p className="mt-1 text-xs font-medium text-tomato-600">{fieldErrors.description}</p>
            )}
          </div>

          <Input
            label="Contact phone"
            name="contactPhone"
            maxLength={30}
            placeholder="+91 98765 43210"
            leftIcon={<Phone className="h-4 w-4" />}
            value={form.contactPhone}
            error={fieldErrors.contactPhone}
            onChange={(e) => setForm((f) => ({ ...f, contactPhone: e.target.value }))}
          />

          <Input
            label="Pickup address"
            name="addressLine"
            required
            maxLength={500}
            leftIcon={<MapPin className="h-4 w-4" />}
            value={form.addressLine}
            error={fieldErrors.addressLine}
            onChange={(e) => setForm((f) => ({ ...f, addressLine: e.target.value }))}
          />

          <div className="grid gap-4 sm:grid-cols-2">
            <Input
              label="Latitude"
              name="latitude"
              required
              inputMode="decimal"
              hint="Between -90 and 90"
              value={form.latitude}
              error={fieldErrors.latitude}
              onChange={(e) => setForm((f) => ({ ...f, latitude: e.target.value }))}
            />
            <Input
              label="Longitude"
              name="longitude"
              required
              inputMode="decimal"
              hint="Between -180 and 180"
              value={form.longitude}
              error={fieldErrors.longitude}
              onChange={(e) => setForm((f) => ({ ...f, longitude: e.target.value }))}
            />
          </div>

          <div className="rounded-2xl border border-cream-200 bg-cream-50/70 p-4">
            <label className="flex cursor-pointer items-center gap-2.5 text-sm font-semibold text-ink-800">
              <input
                type="checkbox"
                checked={form.open}
                onChange={(e) => setForm((f) => ({ ...f, open: e.target.checked }))}
                className="h-4 w-4 rounded border-ink-300 text-herb-600 focus:ring-herb-500"
              />
              Accepting customer orders (open)
            </label>
          </div>
        </div>

        <div className="mt-6 flex flex-wrap items-center justify-end gap-3 border-t border-cream-200 pt-5">
          <Button
            variant="outline"
            disabled={!isDirty || saveMutation.isPending}
            leftIcon={<RotateCcw className="h-4 w-4" />}
            onClick={() => {
              setForm(toFormState(profile));
              setFieldErrors({});
              setFormError(null);
            }}
          >
            Reset
          </Button>
          <Button
            type="submit"
            disabled={!isDirty}
            isLoading={saveMutation.isPending}
            leftIcon={<Save className="h-4 w-4" />}
          >
            Save details
          </Button>
        </div>
      </form>
    </div>
  );
}
