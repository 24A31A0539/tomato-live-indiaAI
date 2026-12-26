import { apiRequest, apiRequestWithMeta } from '../lib/apiClient';
import type { CreateOrderRequest, OrderResponse, PageResponse } from '../types/api';

export interface CreateOrderResult {
  order: OrderResponse;
  replayed: boolean;
  status: number;
}

/**
 * Places a customer order using server-side menu pricing and an explicit Idempotency-Key.
 * Returns HTTP 201 on initial creation or HTTP 200 with Idempotent-Replay: true on safe retry.
 */
export async function createOrder(
  payload: CreateOrderRequest,
  idempotencyKey: string
): Promise<CreateOrderResult> {
  const result = await apiRequestWithMeta<OrderResponse>('/api/orders', {
    method: 'POST',
    auth: true,
    headers: {
      'Idempotency-Key': idempotencyKey,
    },
    body: payload,
  });
  return {
    order: result.data,
    status: result.status,
    replayed: result.headers.get('Idempotent-Replay')?.toLowerCase() === 'true',
  };
}

export function listMyOrders(
  page = 0,
  size = 20,
  signal?: AbortSignal
): Promise<PageResponse<OrderResponse>> {
  const search = new URLSearchParams({
    page: String(page),
    size: String(size),
  });
  return apiRequest<PageResponse<OrderResponse>>(`/api/orders?${search.toString()}`, {
    method: 'GET',
    auth: true,
    signal,
  });
}

export function getMyOrder(orderId: string, signal?: AbortSignal): Promise<OrderResponse> {
  return apiRequest<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}`, {
    method: 'GET',
    auth: true,
    signal,
  });
}
