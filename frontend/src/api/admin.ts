import { apiRequest } from '../lib/apiClient';
import type {
  AdminRestaurantApplicationResponse,
  AdminRiderApplicationResponse,
  ApplicationStatus,
  ApproveRestaurantApplicationResponse,
  ApproveRiderApplicationResponse,
  PageResponse,
  RejectApplicationRequest,
} from '../types/api';

export interface AdminListParams {
  status?: ApplicationStatus;
  page?: number;
  size?: number;
}

export function listAdminRestaurantApplications(
  params: AdminListParams = {},
  signal?: AbortSignal
): Promise<PageResponse<AdminRestaurantApplicationResponse>> {
  const search = new URLSearchParams();
  if (params.status) search.set('status', params.status);
  search.set('page', String(params.page ?? 0));
  search.set('size', String(params.size ?? 20));
  return apiRequest<PageResponse<AdminRestaurantApplicationResponse>>(
    `/api/admin/applications/restaurants?${search.toString()}`,
    { method: 'GET', auth: true, signal }
  );
}

export function approveRestaurantApplication(
  applicationId: string
): Promise<ApproveRestaurantApplicationResponse> {
  return apiRequest<ApproveRestaurantApplicationResponse>(
    `/api/admin/applications/restaurants/${encodeURIComponent(applicationId)}/approve`,
    { method: 'POST', auth: true }
  );
}

export function rejectRestaurantApplication(
  applicationId: string,
  payload: RejectApplicationRequest
): Promise<AdminRestaurantApplicationResponse> {
  return apiRequest<AdminRestaurantApplicationResponse>(
    `/api/admin/applications/restaurants/${encodeURIComponent(applicationId)}/reject`,
    { method: 'POST', auth: true, body: payload }
  );
}

export function listAdminRiderApplications(
  params: AdminListParams = {},
  signal?: AbortSignal
): Promise<PageResponse<AdminRiderApplicationResponse>> {
  const search = new URLSearchParams();
  if (params.status) search.set('status', params.status);
  search.set('page', String(params.page ?? 0));
  search.set('size', String(params.size ?? 20));
  return apiRequest<PageResponse<AdminRiderApplicationResponse>>(
    `/api/admin/applications/riders?${search.toString()}`,
    { method: 'GET', auth: true, signal }
  );
}

export function approveRiderApplication(
  applicationId: string
): Promise<ApproveRiderApplicationResponse> {
  return apiRequest<ApproveRiderApplicationResponse>(
    `/api/admin/applications/riders/${encodeURIComponent(applicationId)}/approve`,
    { method: 'POST', auth: true }
  );
}

export function rejectRiderApplication(
  applicationId: string,
  payload: RejectApplicationRequest
): Promise<AdminRiderApplicationResponse> {
  return apiRequest<AdminRiderApplicationResponse>(
    `/api/admin/applications/riders/${encodeURIComponent(applicationId)}/reject`,
    { method: 'POST', auth: true, body: payload }
  );
}
