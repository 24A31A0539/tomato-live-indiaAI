import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { BellRing, Check, Clock, RefreshCw, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { acceptRiderOffer, getRiderOffers, rejectRiderOffer } from '../../api/rider';
import { useToast } from '../../context/ToastContext';
import { ApiClientError } from '../../lib/apiClient';
import type { RiderProfileResponse } from '../../types/api';
import { Button } from '../ui/Button';
import { StatusBanner } from '../ui/StatusBanner';

const OFFER_POLL_MS = 4_000;
const OFFER_WINDOW_SECONDS = 30;

function shortId(id: string): string {
  return id.length > 13 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

function describeOfferError(err: unknown): string {
  if (err instanceof ApiClientError) {
    if (err.code === 'OFFER_EXPIRED') {
      return 'This offer expired after the 30-second window.';
    }
    if (err.code === 'ORDER_ALREADY_ASSIGNED') {
      return 'Another delivery partner accepted this order first.';
    }
    if (err.code === 'OFFER_NOT_PENDING') {
      return 'This offer is no longer pending.';
    }
    return err.message;
  }
  return 'Could not complete offer action. Please try again.';
}

interface RiderOffersSectionProps {
  riderId: string;
  profile: RiderProfileResponse;
  onOfferResolved: () => void;
}

export function RiderOffersSection({
  riderId,
  profile,
  onOfferResolved,
}: RiderOffersSectionProps) {
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const seenAtRef = useRef<Map<string, number>>(new Map());
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [actionError, setActionError] = useState<string | null>(null);
  const [pendingAction, setPendingAction] = useState<{
    offerId: string;
    kind: 'ACCEPT' | 'REJECT';
  } | null>(null);

  const offersQuery = useQuery({
    queryKey: ['rider', 'offers', riderId],
    queryFn: ({ signal }) => getRiderOffers(riderId, signal),
    enabled: Boolean(riderId),
    refetchInterval: OFFER_POLL_MS,
  });

  const offers = offersQuery.data?.offers ?? [];

  // Record first-seen timestamps to display local ~30s window indicator
  useEffect(() => {
    const map = seenAtRef.current;
    const currentIds = new Set(offers.map((o) => o.offer_id));
    for (const id of Array.from(map.keys())) {
      if (!currentIds.has(id)) {
        map.delete(id);
      }
    }
    const now = Date.now();
    for (const offer of offers) {
      if (!map.has(offer.offer_id)) {
        map.set(offer.offer_id, now);
      }
    }
  }, [offers]);

  useEffect(() => {
    if (offers.length === 0) return;
    const interval = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(interval);
  }, [offers.length]);

  const invalidateRelated = () => {
    void queryClient.invalidateQueries({ queryKey: ['rider', 'offers', riderId] });
    void queryClient.invalidateQueries({ queryKey: ['rider', 'profile', riderId] });
    void queryClient.invalidateQueries({ queryKey: ['rider', 'orders', riderId] });
    onOfferResolved();
  };

  const acceptMutation = useMutation({
    mutationFn: (offerId: string) => acceptRiderOffer(riderId, offerId),
    onMutate: (offerId) => {
      setActionError(null);
      setPendingAction({ offerId, kind: 'ACCEPT' });
    },
    onSuccess: (res) => {
      invalidateRelated();
      notify(
        'success',
        'Delivery accepted',
        `Order #${shortId(res.order_id)} has been added to your active deliveries.`
      );
    },
    onError: (err) => {
      const msg = describeOfferError(err);
      setActionError(msg);
      invalidateRelated();
      notify('error', 'Offer unavailable', msg);
    },
    onSettled: () => {
      setPendingAction(null);
    },
  });

  const rejectMutation = useMutation({
    mutationFn: (offerId: string) => rejectRiderOffer(riderId, offerId),
    onMutate: (offerId) => {
      setActionError(null);
      setPendingAction({ offerId, kind: 'REJECT' });
    },
    onSuccess: () => {
      invalidateRelated();
      notify('info', 'Offer declined', 'This order has been passed to other nearby riders.');
    },
    onError: (err) => {
      const msg = describeOfferError(err);
      setActionError(msg);
      invalidateRelated();
      notify('error', 'Could not decline offer', msg);
    },
    onSettled: () => {
      setPendingAction(null);
    },
  });

  const isMutating = acceptMutation.isPending || rejectMutation.isPending;
  const capacityFull = profile.activeCapacity + profile.reservedCapacity >= profile.maxCapacity;

  return (
    <section className="overflow-hidden rounded-3xl border border-ink-200/80 bg-white shadow-[var(--shadow-soft)]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-cream-200 px-5 py-4 sm:px-6">
        <div className="flex items-center gap-2.5">
          <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-tomato-50 text-tomato-500">
            <BellRing className="h-4 w-4" />
          </span>
          <div>
            <h2 className="font-display text-lg font-bold text-ink-950">
              Incoming delivery offers
            </h2>
            <p className="text-xs text-ink-500">
              Checking every 4s · Each offer stays open for ~30 seconds
            </p>
          </div>
        </div>

        <Button
          size="sm"
          variant="outline"
          isLoading={offersQuery.isFetching}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={() => void offersQuery.refetch()}
        >
          Refresh offers
        </Button>
      </div>

      <div className="p-5 sm:p-6">
        {actionError && (
          <StatusBanner tone="warning" title="Offer status changed" className="mb-4">
            {actionError}
          </StatusBanner>
        )}

        {!profile.online && offers.length === 0 && (
          <StatusBanner tone="info" title="You are currently offline">
            Share your GPS coordinates above to go online and become eligible for nearby delivery
            offers.
          </StatusBanner>
        )}

        {profile.online && capacityFull && offers.length === 0 && (
          <StatusBanner tone="info" title="At current delivery capacity">
            You are handling {profile.activeCapacity} of {profile.maxCapacity} active delivery
            slot(s). Complete your current drop-off to receive new offers.
          </StatusBanner>
        )}

        {offersQuery.isLoading && (
          <div className="h-24 animate-pulse rounded-2xl bg-cream-100" />
        )}

        {offersQuery.isError && !offersQuery.isLoading && (
          <StatusBanner tone="error" title="Could not check offers">
            {offersQuery.error instanceof ApiClientError
              ? offersQuery.error.message
              : 'Please check your connection and try again.'}
          </StatusBanner>
        )}

        {!offersQuery.isLoading &&
          !offersQuery.isError &&
          offers.length === 0 &&
          profile.online &&
          !capacityFull && (
            <div className="rounded-2xl border border-dashed border-ink-200 bg-cream-50/60 px-6 py-10 text-center">
              <Clock className="mx-auto h-7 w-7 text-ink-400" />
              <p className="mt-2 font-display text-base font-bold text-ink-950">
                No active offers right now
              </p>
              <p className="mt-1 text-xs text-ink-500">
                Keep your GPS heartbeat active. Nearby ready orders appear here automatically.
              </p>
            </div>
          )}

        {offers.length > 0 && (
          <div className="space-y-3">
            {offers.map((offer) => {
              const seenAt = seenAtRef.current.get(offer.offer_id) ?? nowMs;
              const elapsedSec = Math.max(0, Math.floor((nowMs - seenAt) / 1000));
              const approxRemaining = Math.max(0, OFFER_WINDOW_SECONDS - elapsedSec);
              const isAccepting =
                acceptMutation.isPending &&
                pendingAction?.offerId === offer.offer_id &&
                pendingAction.kind === 'ACCEPT';
              const isRejecting =
                rejectMutation.isPending &&
                pendingAction?.offerId === offer.offer_id &&
                pendingAction.kind === 'REJECT';

              return (
                <div
                  key={offer.offer_id}
                  className="flex flex-col gap-4 rounded-2xl border border-tomato-200 bg-tomato-50/40 p-4 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="rounded-full bg-tomato-500 px-2.5 py-0.5 text-[11px] font-bold text-white">
                        New offer
                      </span>
                      <span className="text-xs font-semibold text-ink-600">
                        ~{approxRemaining}s left in view
                      </span>
                    </div>
                    <p className="mt-2 font-mono text-sm font-bold text-ink-950">
                      Order #{shortId(offer.order_id)}
                    </p>
                    <p className="mt-0.5 font-mono text-[11px] text-ink-500">
                      Offer {offer.offer_id} · Full pickup &amp; drop-off details unlock after
                      acceptance
                    </p>
                  </div>

                  <div className="flex flex-wrap items-center gap-2.5 sm:shrink-0">
                    <Button
                      size="sm"
                      variant="outline"
                      isLoading={isRejecting}
                      disabled={isMutating}
                      leftIcon={<X className="h-4 w-4" />}
                      onClick={() => rejectMutation.mutate(offer.offer_id)}
                    >
                      Decline
                    </Button>
                    <Button
                      size="sm"
                      isLoading={isAccepting}
                      disabled={isMutating}
                      leftIcon={<Check className="h-4 w-4" />}
                      onClick={() => acceptMutation.mutate(offer.offer_id)}
                    >
                      Accept delivery
                    </Button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </section>
  );
}
