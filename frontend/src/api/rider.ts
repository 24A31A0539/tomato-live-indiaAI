import { apiRequest } from '../lib/apiClient';
import type {
  OfferActionResponse,
  OrderResponse,
  OrderStatus,
  PageResponse,
  RiderLocationResponse,
  RiderOffersResponse,
  RiderOrderResponse,
  RiderOrderTargetStatus,
  RiderProfileResponse,
  UpdateOrderStatusRequest,
  UpdateRiderLocationRequest,
} from '../types/api';

export interface RiderOrderListParams {
  status?: OrderStatus;
  page?: number;
  size?: number;
}

export function getRiderProfile(riderId: string, signal?: AbortSignal): Promise<RiderProfileResponse> {
  return apiRequest<RiderProfileResponse>(`/api/riders/${encodeURIComponent(riderId)}/profile`, {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function goRiderOffline(riderId: string): Promise<RiderProfileResponse> {
  return apiRequest<RiderProfileResponse>(`/api/riders/${encodeURIComponent(riderId)}/offline`, {
    method: 'POST',
    auth: true,
  });
}

export function updateRiderLocation(
  riderId: string,
  payload: UpdateRiderLocationRequest
): Promise<RiderLocationResponse> {
  return apiRequest<RiderLocationResponse>(`/api/riders/${encodeURIComponent(riderId)}/location`, {
    method: 'POST',
    auth: true,
    body: payload,
  });
}

export function getRiderOffers(riderId: string, signal?: AbortSignal): Promise<RiderOffersResponse> {
  return apiRequest<RiderOffersResponse>(`/api/riders/${encodeURIComponent(riderId)}/offers`, {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function acceptRiderOffer(riderId: string, offerId: string): Promise<OfferActionResponse> {
  return apiRequest<OfferActionResponse>(
    `/api/riders/${encodeURIComponent(riderId)}/offers/${encodeURIComponent(offerId)}/accept`,
    {
      method: 'POST',
      auth: true,
    }
  );
}

export function rejectRiderOffer(riderId: string, offerId: string): Promise<OfferActionResponse> {
  return apiRequest<OfferActionResponse>(
    `/api/riders/${encodeURIComponent(riderId)}/offers/${encodeURIComponent(offerId)}/reject`,
    {
      method: 'POST',
      auth: true,
    }
  );
}

export function listRiderOrders(
  riderId: string,
  params: RiderOrderListParams = {},
  signal?: AbortSignal
): Promise<PageResponse<RiderOrderResponse>> {
  const search = new URLSearchParams();
  if (params.status) search.set('status', params.status);
  search.set('page', String(params.page ?? 0));
  search.set('size', String(params.size ?? 20));
  return apiRequest<PageResponse<RiderOrderResponse>>(
    `/api/riders/${encodeURIComponent(riderId)}/orders?${search.toString()}`,
    {
      method: 'GET',
      auth: true,
      signal,
    }
  );
}

/**
 * Transitions an assigned order strictly to a rider-permitted state (`PICKED_UP` or `DELIVERED`).
 */
export function updateRiderOrderStatus(
  orderId: string,
  status: RiderOrderTargetStatus
): Promise<OrderResponse> {
  const body: UpdateOrderStatusRequest = { status };
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/status`, {
    method: 'POST',
    auth: true,
    body,
  });
}
