import { useCallback, useEffect, useRef, useState } from 'react';
import { connectOrderTrackingStream, type ParsedTrackingEvent } from '../api/tracking';
import { ApiClientError } from '../lib/apiClient';
import type {
  DispatchStatus,
  EtaPayload,
  OrderStatus,
  PaymentStatus,
  RiderTrackingPayload,
  TrackingDeliveryCoords,
  TrackingRestaurantCoords,
} from '../types/api';

export type TrackingConnectionState =
  | 'idle'
  | 'connecting'
  | 'live'
  | 'reconnecting'
  | 'degraded'
  | 'completed'
  | 'error';

export interface LiveTrackingState {
  status: OrderStatus | null;
  paymentStatus: PaymentStatus | null;
  dispatchStatus: DispatchStatus | null;
  updatedAt: string | null;
  restaurant: TrackingRestaurantCoords | null;
  delivery: TrackingDeliveryCoords | null;
  rider: RiderTrackingPayload | null;
  eta: EtaPayload | null;
  degraded: boolean;
  replayGap: boolean;
  lastEventAt: string | null;
  connectionState: TrackingConnectionState;
  errorMessage: string | null;
  errorCode: string | null;
}

const STATUS_RANK: Record<OrderStatus, number> = {
  PLACED: 1,
  ACCEPTED: 2,
  READY: 3,
  PICKED_UP: 4,
  DELIVERED: 5,
};

const BACKOFF_MS = [1000, 2000, 4000, 8000, 15000];

const INITIAL_STATE: LiveTrackingState = {
  status: null,
  paymentStatus: null,
  dispatchStatus: null,
  updatedAt: null,
  restaurant: null,
  delivery: null,
  rider: null,
  eta: null,
  degraded: false,
  replayGap: false,
  lastEventAt: null,
  connectionState: 'idle',
  errorMessage: null,
  errorCode: null,
};

function parseMs(iso: string | null | undefined): number | null {
  if (!iso) return null;
  const ms = Date.parse(iso);
  return Number.isFinite(ms) ? ms : null;
}

function compareStreamIds(a: string, b: string): number | null {
  const split = (val: string): [number, number] | null => {
    const dash = val.indexOf('-');
    if (dash <= 0 || dash >= val.length - 1) return null;
    const ms = Number(val.slice(0, dash));
    const seq = Number(val.slice(dash + 1));
    if (!Number.isFinite(ms) || !Number.isFinite(seq) || ms < 0 || seq < 0) return null;
    return [ms, seq];
  };
  const pa = split(a);
  const pb = split(b);
  if (!pa || !pb) return null;
  return pa[0] !== pb[0] ? pa[0] - pb[0] : pa[1] - pb[1];
}

function isValidStreamId(id: string | null): id is string {
  return Boolean(id && compareStreamIds(id, '0-0') !== null);
}

interface UseOrderTrackingOptions {
  orderId: string;
  enabled: boolean;
  initialStatus?: OrderStatus;
  onStatusAdvance?: (status: OrderStatus, paymentStatus: PaymentStatus | null) => void;
  onUnauthorized?: () => void;
}

export function useOrderTracking({
  orderId,
  enabled,
  initialStatus,
  onStatusAdvance,
  onUnauthorized,
}: UseOrderTrackingOptions) {
  const [state, setState] = useState<LiveTrackingState>(() => ({
    ...INITIAL_STATE,
    status: initialStatus ?? null,
    connectionState: initialStatus === 'DELIVERED' ? 'completed' : 'idle',
  }));
  const [reconnectNonce, setReconnectNonce] = useState(0);

  const lastMilestoneIdRef = useRef<string | null>(null);
  const lastStatusRankRef = useRef<number>(initialStatus ? STATUS_RANK[initialStatus] : 0);
  const lastStatusAtMsRef = useRef<number | null>(null);
  const lastAssignedAtMsRef = useRef<number | null>(null);
  const lastLocationTsMsRef = useRef<number | null>(null);
  const lastPaymentStatusRef = useRef<PaymentStatus | null>(null);

  const onStatusAdvanceRef = useRef(onStatusAdvance);
  onStatusAdvanceRef.current = onStatusAdvance;
  const onUnauthorizedRef = useRef(onUnauthorized);
  onUnauthorizedRef.current = onUnauthorized;

  // Reset tracking refs when switching orders
  useEffect(() => {
    lastMilestoneIdRef.current = null;
    lastStatusRankRef.current = initialStatus ? STATUS_RANK[initialStatus] : 0;
    lastStatusAtMsRef.current = null;
    lastAssignedAtMsRef.current = null;
    lastLocationTsMsRef.current = null;
    lastPaymentStatusRef.current = null;
    setState({
      ...INITIAL_STATE,
      status: initialStatus ?? null,
      connectionState: initialStatus === 'DELIVERED' ? 'completed' : 'idle',
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [orderId]);

  // Raise monotonic floor if REST fetch discovers a newer status
  useEffect(() => {
    if (!initialStatus) return;
    const rank = STATUS_RANK[initialStatus];
    if (rank > lastStatusRankRef.current) {
      lastStatusRankRef.current = rank;
      setState((prev) => ({
        ...prev,
        status: initialStatus,
        connectionState: initialStatus === 'DELIVERED' ? 'completed' : prev.connectionState,
      }));
    }
  }, [initialStatus]);

  const reconnect = useCallback(() => {
    setReconnectNonce((n) => n + 1);
  }, []);

  useEffect(() => {
    if (!enabled || !orderId) {
      return;
    }
    if (lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
      setState((prev) => ({
        ...prev,
        status: 'DELIVERED',
        connectionState: 'completed',
        errorMessage: null,
        errorCode: null,
      }));
      return;
    }

    let cancelled = false;
    let attempt = 0;
    let retryTimer: number | null = null;
    let currentController: AbortController | null = null;

    const advanceMilestoneId = (id: string | null) => {
      if (!isValidStreamId(id)) return;
      const cur = lastMilestoneIdRef.current;
      if (!cur || (compareStreamIds(id, cur) ?? -1) > 0) {
        lastMilestoneIdRef.current = id;
      }
    };

    const applyEvent = (parsed: ParsedTrackingEvent) => {
      const nowIso = new Date().toISOString();

      if (parsed.event === 'snapshot') {
        const snap = parsed.data;
        if (!snap.degraded) {
          advanceMilestoneId(parsed.id);
        }
        const snapRank = STATUS_RANK[snap.status];
        const snapAtMs = parseMs(snap.updated_at);
        const snapLocMs = parseMs(snap.rider?.location?.timestamp);

        const prevRank = lastStatusRankRef.current;
        const prevPay = lastPaymentStatusRef.current;
        if (snapRank > lastStatusRankRef.current) {
          lastStatusRankRef.current = snapRank;
          lastStatusAtMsRef.current = snapAtMs;
        } else if (snapRank === lastStatusRankRef.current && snapAtMs !== null) {
          if (lastStatusAtMsRef.current === null || snapAtMs > lastStatusAtMsRef.current) {
            lastStatusAtMsRef.current = snapAtMs;
          }
        }
        if (snapLocMs !== null && (lastLocationTsMsRef.current === null || snapLocMs > lastLocationTsMsRef.current)) {
          lastLocationTsMsRef.current = snapLocMs;
        }
        lastPaymentStatusRef.current = snap.payment_status;

        setState((prev) => {
          const acceptedStatus =
            snapRank >= (prev.status ? STATUS_RANK[prev.status] : 0) ? snap.status : prev.status;

          // Keep fresher live rider location if snapshot arrived slightly behind a live GPS frame
          let nextRider = snap.rider;
          if (
            prev.rider?.id &&
            snap.rider?.id === prev.rider.id &&
            prev.rider.location &&
            (!snap.rider.location ||
              (parseMs(prev.rider.location.timestamp) ?? -1) >
                (parseMs(snap.rider.location.timestamp) ?? -1))
          ) {
            nextRider = { ...snap.rider, location: prev.rider.location };
          }

          return {
            ...prev,
            status: acceptedStatus,
            paymentStatus: snap.payment_status,
            dispatchStatus: snap.dispatch_status,
            updatedAt: snap.updated_at,
            restaurant: snap.restaurant ?? prev.restaurant,
            delivery: snap.delivery ?? prev.delivery,
            rider: nextRider,
            eta: snap.eta ?? prev.eta,
            degraded: snap.degraded,
            replayGap: snap.replay_gap,
            lastEventAt: nowIso,
            connectionState:
              acceptedStatus === 'DELIVERED'
                ? 'completed'
                : snap.degraded
                  ? 'degraded'
                  : 'live',
            errorMessage: null,
            errorCode: null,
          };
        });

        if (snapRank > prevRank || (prevPay !== null && prevPay !== snap.payment_status)) {
          onStatusAdvanceRef.current?.(snap.status, snap.payment_status);
        }
        return;
      }

      if (parsed.event === 'status') {
        advanceMilestoneId(parsed.id);
        const ev = parsed.data;
        const incRank = STATUS_RANK[ev.status];
        const incAtMs = parseMs(ev.timestamp);

        if (incRank < lastStatusRankRef.current) {
          return;
        }
        if (
          incRank === lastStatusRankRef.current &&
          (lastStatusAtMsRef.current === null || incAtMs === null || incAtMs <= lastStatusAtMsRef.current)
        ) {
          return;
        }

        const prevRank = lastStatusRankRef.current;
        const prevPay = lastPaymentStatusRef.current;
        lastStatusRankRef.current = incRank;
        if (incAtMs !== null) {
          lastStatusAtMsRef.current = incAtMs;
        }
        lastPaymentStatusRef.current = ev.payment_status;

        setState((prev) => ({
          ...prev,
          status: ev.status,
          paymentStatus: ev.payment_status,
          dispatchStatus: ev.dispatch_status,
          updatedAt: ev.timestamp,
          eta: ev.eta ?? prev.eta,
          degraded: false,
          lastEventAt: nowIso,
          connectionState: ev.status === 'DELIVERED' ? 'completed' : 'live',
        }));

        if (incRank > prevRank || prevPay !== ev.payment_status) {
          onStatusAdvanceRef.current?.(ev.status, ev.payment_status);
        }
        return;
      }

      if (parsed.event === 'rider_assigned') {
        // Strictly decoupled from order status — NEVER reads or updates `status` or `paymentStatus`
        advanceMilestoneId(parsed.id);
        if (lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
          return;
        }
        const ev = parsed.data;
        const assignedMs = parseMs(ev.assigned_at);
        if (
          lastAssignedAtMsRef.current !== null &&
          assignedMs !== null &&
          assignedMs < lastAssignedAtMsRef.current
        ) {
          return;
        }
        if (assignedMs !== null) {
          lastAssignedAtMsRef.current = assignedMs;
        }
        const locMs = parseMs(ev.rider?.location?.timestamp);
        if (locMs !== null && (lastLocationTsMsRef.current === null || locMs > lastLocationTsMsRef.current)) {
          lastLocationTsMsRef.current = locMs;
        }

        setState((prev) => {
          let nextRider = ev.rider ?? prev.rider;
          if (
            prev.rider?.id &&
            ev.rider?.id === prev.rider.id &&
            prev.rider.location &&
            ev.rider.location &&
            (parseMs(prev.rider.location.timestamp) ?? -1) >
              (parseMs(ev.rider.location.timestamp) ?? -1)
          ) {
            nextRider = { ...ev.rider, location: prev.rider.location };
          }
          return {
            ...prev,
            dispatchStatus: ev.dispatch_status,
            rider: nextRider,
            eta: ev.eta ?? prev.eta,
            lastEventAt: nowIso,
            connectionState: prev.connectionState === 'completed' ? 'completed' : 'live',
          };
        });
        return;
      }

      if (parsed.event === 'location') {
        // Never updates lastMilestoneId and never mutates order status
        if (lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
          return;
        }
        const ev = parsed.data;
        const locMs = parseMs(ev.location_timestamp);
        if (locMs === null) {
          return;
        }
        if (lastLocationTsMsRef.current !== null && locMs <= lastLocationTsMsRef.current) {
          return;
        }
        lastLocationTsMsRef.current = locMs;

        setState((prev) => ({
          ...prev,
          rider: {
            id: ev.rider_id,
            online: ev.online,
            location: {
              lat: ev.lat,
              lng: ev.lng,
              timestamp: ev.location_timestamp,
              stale: !ev.online,
            },
          },
          eta: ev.eta ?? prev.eta,
          degraded: false,
          lastEventAt: nowIso,
          connectionState: prev.connectionState === 'completed' ? 'completed' : 'live',
        }));
        return;
      }

      if (parsed.event === 'rider_offline') {
        advanceMilestoneId(parsed.id);
        if (lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
          return;
        }
        const ev = parsed.data;
        const offLocMs = parseMs(ev.last_location_at);
        if (
          lastLocationTsMsRef.current !== null &&
          offLocMs !== null &&
          offLocMs < lastLocationTsMsRef.current
        ) {
          return;
        }

        setState((prev) => {
          if (!prev.rider) {
            return {
              ...prev,
              lastEventAt: nowIso,
            };
          }
          return {
            ...prev,
            rider: {
              ...prev.rider,
              online: false,
              location: prev.rider.location
                ? {
                    ...prev.rider.location,
                    stale: ev.location_stale,
                    timestamp: ev.last_location_at ?? prev.rider.location.timestamp,
                  }
                : null,
            },
            lastEventAt: nowIso,
          };
        });
      }
    };

    const scheduleReconnect = () => {
      if (cancelled || lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
        return;
      }
      const delay = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
      attempt += 1;
      setState((prev) => ({
        ...prev,
        connectionState: prev.status === 'DELIVERED' ? 'completed' : 'reconnecting',
      }));
      retryTimer = window.setTimeout(() => {
        void runLoop();
      }, delay);
    };

    const runLoop = async () => {
      if (cancelled || lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
        return;
      }

      const controller = new AbortController();
      currentController = controller;

      setState((prev) => ({
        ...prev,
        connectionState:
          prev.status === 'DELIVERED'
            ? 'completed'
            : attempt > 0
              ? 'reconnecting'
              : 'connecting',
        errorMessage: null,
        errorCode: null,
      }));

      try {
        await connectOrderTrackingStream({
          orderId,
          lastEventId: lastMilestoneIdRef.current,
          signal: controller.signal,
          onOpen: () => {
            if (cancelled) return;
            attempt = 0;
            setState((prev) => ({
              ...prev,
              connectionState:
                prev.status === 'DELIVERED'
                  ? 'completed'
                  : prev.degraded
                    ? 'degraded'
                    : 'live',
              errorMessage: null,
              errorCode: null,
            }));
          },
          onHeartbeat: () => {
            if (cancelled) return;
            setState((prev) => ({ ...prev, lastEventAt: new Date().toISOString() }));
          },
          onEvent: applyEvent,
          onUnauthorized: () => onUnauthorizedRef.current?.(),
        });

        if (!cancelled) {
          if (lastStatusRankRef.current >= STATUS_RANK.DELIVERED) {
            setState((prev) => ({ ...prev, connectionState: 'completed' }));
          } else {
            scheduleReconnect();
          }
        }
      } catch (err) {
        if (cancelled || (err instanceof DOMException && err.name === 'AbortError')) {
          return;
        }
        if (err instanceof ApiClientError && (err.status === 401 || err.status === 403 || err.status === 404)) {
          setState((prev) => ({
            ...prev,
            connectionState: 'error',
            errorCode: err.code,
            errorMessage: err.message,
          }));
          return;
        }
        scheduleReconnect();
      }
    };

    void runLoop();

    return () => {
      cancelled = true;
      if (retryTimer !== null) {
        window.clearTimeout(retryTimer);
      }
      currentController?.abort();
    };
  }, [orderId, enabled, reconnectNonce]);

  return {
    tracking: state,
    reconnect,
  };
}
