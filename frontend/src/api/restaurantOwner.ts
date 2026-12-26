import { apiRequest } from '../lib/apiClient';
import type {
  MenuItemRequest,
  MenuItemResponse,
  OrderResponse,
  OrderStatus,
  PageResponse,
  PaymentStatus,
  RestaurantOrderTargetStatus,
  RestaurantResponse,
  UpdateMenuItemAvailabilityRequest,
  UpdateOrderStatusRequest,
  UpdateRestaurantOpenRequest,
  UpdateRestaurantProfileRequest,
} from '../types/api';

export interface RestaurantOrderListParams {
  status?: OrderStatus;
  paymentStatus?: PaymentStatus;
  page?: number;
  size?: number;
}

export function getOwnerRestaurantProfile(signal?: AbortSignal): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>('/api/restaurant/profile', {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function updateOwnerRestaurantProfile(
  payload: UpdateRestaurantProfileRequest
): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>('/api/restaurant/profile', {
    method: 'PUT',
    auth: true,
    body: payload,
  });
}

export function updateOwnerRestaurantOpen(
  payload: UpdateRestaurantOpenRequest
): Promise<RestaurantResponse> {
  return apiRequest<RestaurantResponse>('/api/restaurant/profile/open', {
    method: 'PATCH',
    auth: true,
    body: payload,
  });
}

export function listOwnerMenuItems(signal?: AbortSignal): Promise<MenuItemResponse[]> {
  return apiRequest<MenuItemResponse[]>('/api/restaurant/menu/items', {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function createOwnerMenuItem(payload: MenuItemRequest): Promise<MenuItemResponse> {
  return apiRequest<MenuItemResponse>('/api/restaurant/menu/items', {
    method: 'POST',
    auth: true,
    body: payload,
  });
}

export function updateOwnerMenuItem(
  itemId: string,
  payload: MenuItemRequest
): Promise<MenuItemResponse> {
  return apiRequest<MenuItemResponse>(
    `/api/restaurant/menu/items/${encodeURIComponent(itemId)}`,
    {
      method: 'PUT',
      auth: true,
      body: payload,
    }
  );
}

export function updateOwnerMenuItemAvailability(
  itemId: string,
  payload: UpdateMenuItemAvailabilityRequest
): Promise<MenuItemResponse> {
  return apiRequest<MenuItemResponse>(
    `/api/restaurant/menu/items/${encodeURIComponent(itemId)}/availability`,
    {
      method: 'PATCH',
      auth: true,
      body: payload,
    }
  );
}

export function deleteOwnerMenuItem(itemId: string): Promise<void> {
  return apiRequest<void>(`/api/restaurant/menu/items/${encodeURIComponent(itemId)}`, {
    method: 'DELETE',
    auth: true,
  });
}

export function listRestaurantOrders(
  params: RestaurantOrderListParams = {},
  signal?: AbortSignal
): Promise<PageResponse<OrderResponse>> {
  const search = new URLSearchParams();
  if (params.status) search.set('status', params.status);
  if (params.paymentStatus) search.set('paymentStatus', params.paymentStatus);
  search.set('page', String(params.page ?? 0));
  search.set('size', String(params.size ?? 20));
  return apiRequest<PageResponse<OrderResponse>>(
    `/api/restaurant/orders?${search.toString()}`,
    {
      method: 'GET',
      auth: true,
      signal,
    }
  );
}

export function getRestaurantOrder(orderId: string, signal?: AbortSignal): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/restaurant/orders/${encodeURIComponent(orderId)}`, {
    method: 'GET',
    auth: true,
    signal,
  });
}

/**
 * Transitions an order strictly to a restaurant-permitted state (`ACCEPTED` or `READY`).
 * Constraining the argument prevents dual-role accounts from dispatching rider transitions here.
 */
export function updateRestaurantOrderStatus(
  orderId: string,
  status: RestaurantOrderTargetStatus
): Promise<OrderResponse> {
  const body: UpdateOrderStatusRequest = { status };
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/status`, {
    method: 'POST',
    auth: true,
    body,
  });
}
