import { apiRequest } from '../lib/apiClient';
import type { OrderPaymentsResponse, PaymentResponse } from '../types/api';

export function initiatePayment(orderId: string): Promise<PaymentResponse> {
  return apiRequest<PaymentResponse>('/api/payments/initiate', {
    method: 'POST',
    auth: true,
    body: { orderId },
  });
}

export function getOrderPayments(
  orderId: string,
  signal?: AbortSignal
): Promise<OrderPaymentsResponse> {
  return apiRequest<OrderPaymentsResponse>(
    `/api/payments/orders/${encodeURIComponent(orderId)}`,
    {
      method: 'GET',
      auth: true,
      signal,
    }
  );
}
