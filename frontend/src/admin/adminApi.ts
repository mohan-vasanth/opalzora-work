import { createContext, useContext } from 'react';
import { ApiError, KNOWN_CODES, prepareUpload, request, statusToCode } from '../api/httpApi';
import type { ApiErrorCode } from '../api/errors';
import type {
  AdminProject,
  AuditRow,
  ChecklistInput,
  ChecklistItem,
  Customer,
  CustomerQuery,
  CustomerWithPassword,
  DashboardSummary,
  Inspection,
  InspectionInput,
  InspectionStage,
  Paged,
  Photo,
  PhotoUploadInput,
  ProjectInput,
  ProjectQuery,
  ProjectStatus,
  Report,
  ReportInput,
  ReportListItem,
  Stage,
  UploadResponse,
} from './types';

export type Progress = (percent: number) => void;

/** Everything the admin dashboard can do. The real implementation talks to /api/admin/**; tests inject a fake. */
export interface AdminApi {
  listCustomers(q: CustomerQuery): Promise<Paged<Customer>>;
  getCustomer(id: string): Promise<Customer>;
  createCustomer(input: { fullName: string; email: string; phone: string | null }): Promise<CustomerWithPassword>;
  updateCustomer(id: string, input: { fullName: string; phone: string | null }): Promise<Customer>;
  setCustomerActive(id: string, active: boolean): Promise<{ customer: Customer; providerSynced: boolean }>;
  resetCustomerPassword(id: string): Promise<CustomerWithPassword>;

  listProjects(q: ProjectQuery): Promise<Paged<AdminProject>>;
  getProject(id: string): Promise<AdminProject>;
  createProject(input: ProjectInput): Promise<AdminProject>;
  updateProject(id: string, input: ProjectInput): Promise<AdminProject>;
  setProjectStatus(id: string, status: ProjectStatus): Promise<AdminProject>;
  listStages(projectId: string): Promise<Stage[]>;
  updateStage(projectId: string, stageId: string, input: { name?: string; status?: string }): Promise<Stage[]>;

  listPhotoDates(projectId: string): Promise<string[]>;
  listPhotos(projectId: string, q: { date?: string; stageId?: string }): Promise<Photo[]>;
  uploadPhotos(projectId: string, input: PhotoUploadInput, onProgress: Progress): Promise<UploadResponse>;
  deletePhoto(photoId: string): Promise<void>;

  listReports(projectId: string): Promise<ReportListItem[]>;
  getReport(projectId: string, date: string): Promise<Report>;
  createReport(projectId: string, input: ReportInput): Promise<Report>;
  updateReport(reportId: string, input: ReportInput): Promise<Report>;

  listInspections(projectId: string): Promise<Inspection[]>;
  createInspection(projectId: string, stage: InspectionStage): Promise<Inspection>;
  updateInspection(id: string, input: InspectionInput): Promise<Inspection>;
  addChecklistItem(inspectionId: string, input: ChecklistInput): Promise<ChecklistItem>;
  updateChecklistItem(id: string, input: ChecklistInput): Promise<ChecklistItem>;
  deleteChecklistItem(id: string): Promise<void>;
  uploadInspectionPhotos(inspectionId: string, files: File[], captions: string[], onProgress: Progress): Promise<UploadResponse>;
  deleteInspectionPhoto(photoId: string): Promise<void>;

  listAudit(q: { projectId?: string; limit?: number }): Promise<AuditRow[]>;
  getDashboardSummary(): Promise<DashboardSummary>;
}

const e = encodeURIComponent;

function qs(params: Record<string, string | number | undefined>): string {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== '') sp.set(k, String(v));
  const s = sp.toString();
  return s ? `?${s}` : '';
}

/** multipart upload with progress. The browser sets the multipart boundary itself; the CSRF token goes in the header. */
function xhrUpload<T>(path: string, form: FormData, csrf: string, onProgress: Progress): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', `/api${path}`);
    xhr.withCredentials = true;
    xhr.setRequestHeader('Accept', 'application/json');
    if (csrf) xhr.setRequestHeader('X-XSRF-TOKEN', csrf);
    xhr.upload.onprogress = (ev) => {
      if (ev.lengthComputable) onProgress(Math.round((ev.loaded / ev.total) * 100));
    };
    xhr.onerror = () => reject(new ApiError('NETWORK', 'Network request failed'));
    xhr.onload = () => {
      type Envelope = { success?: boolean; data?: T; error?: { code?: string; message?: string; fieldErrors?: Record<string, string> } };
      const parse = (): Envelope | null => {
        try {
          return JSON.parse(xhr.responseText) as Envelope;
        } catch {
          return null;
        }
      };
      const payload = parse();
      if (xhr.status >= 200 && xhr.status < 300 && payload?.success !== false && payload) {
        onProgress(100);
        resolve(payload.data as T);
        return;
      }
      const raw = payload?.error?.code as ApiErrorCode | undefined;
      const code = raw && KNOWN_CODES.includes(raw) ? raw : xhr.status === 413 ? 'VALIDATION_FAILED' : statusToCode(xhr.status);
      reject(new ApiError(code, payload?.error?.message ?? 'Upload failed', xhr.status, payload?.error?.fieldErrors ?? {}));
    };
    xhr.send(form);
  });
}

function photoForm(input: PhotoUploadInput): FormData {
  const f = new FormData();
  f.append('photoDate', input.photoDate);
  if (input.stageId) f.append('stageId', input.stageId);
  if (input.takenAt) f.append('takenAt', input.takenAt);
  input.files.forEach((file, i) => {
    f.append('files', file, file.name);
    f.append('captions', input.captions[i] ?? '');
  });
  return f;
}

export const httpAdminApi: AdminApi = {
  listCustomers: (q) => request('GET', `/admin/customers${qs({ q: q.q, page: q.page, size: q.size })}`),
  getCustomer: (id) => request('GET', `/admin/customers/${e(id)}`),
  createCustomer: (input) => request('POST', '/admin/customers', input),
  updateCustomer: (id, input) => request('PUT', `/admin/customers/${e(id)}`, input),
  setCustomerActive: (id, active) => request('PATCH', `/admin/customers/${e(id)}/status`, { active }),
  resetCustomerPassword: (id) => request('POST', `/admin/customers/${e(id)}/reset-password`),

  listProjects: (q) => request('GET', `/admin/projects${qs({ q: q.q, customerId: q.customerId, status: q.status, page: q.page, size: q.size })}`),
  getProject: (id) => request('GET', `/admin/projects/${e(id)}`),
  createProject: (input) => request('POST', '/admin/projects', input),
  updateProject: (id, input) => request('PUT', `/admin/projects/${e(id)}`, input),
  setProjectStatus: (id, status) => request('PATCH', `/admin/projects/${e(id)}/status`, { status }),
  listStages: (projectId) => request('GET', `/admin/projects/${e(projectId)}/stages`),
  updateStage: (projectId, stageId, input) => request('PATCH', `/admin/projects/${e(projectId)}/stages/${e(stageId)}`, input),

  listPhotoDates: (projectId) => request('GET', `/projects/${e(projectId)}/photo-dates`),
  listPhotos: (projectId, q) => request('GET', `/projects/${e(projectId)}/photos${qs({ date: q.date, stageId: q.stageId })}`),
  async uploadPhotos(projectId, input, onProgress) {
    const csrf = await prepareUpload();
    return xhrUpload(`/admin/projects/${e(projectId)}/photos`, photoForm(input), csrf, onProgress);
  },
  deletePhoto: (photoId) => request('DELETE', `/admin/photos/${e(photoId)}`),

  listReports: (projectId) => request('GET', `/projects/${e(projectId)}/reports`),
  getReport: (projectId, date) => request('GET', `/projects/${e(projectId)}/reports/${e(date)}`),
  createReport: (projectId, input) => request('POST', `/admin/projects/${e(projectId)}/reports`, input),
  updateReport: (reportId, input) => request('PUT', `/admin/reports/${e(reportId)}`, input),

  listInspections: (projectId) => request('GET', `/projects/${e(projectId)}/inspections`),
  createInspection: (projectId, stage) => request('POST', `/admin/projects/${e(projectId)}/inspections`, { stage }),
  updateInspection: (id, input) => request('PUT', `/admin/inspections/${e(id)}`, input),
  addChecklistItem: (inspectionId, input) => request('POST', `/admin/inspections/${e(inspectionId)}/checklist`, input),
  updateChecklistItem: (id, input) => request('PUT', `/admin/checklist/${e(id)}`, input),
  deleteChecklistItem: (id) => request('DELETE', `/admin/checklist/${e(id)}`),
  async uploadInspectionPhotos(inspectionId, files, captions, onProgress) {
    const csrf = await prepareUpload();
    const f = new FormData();
    files.forEach((file, i) => {
      f.append('files', file, file.name);
      f.append('captions', captions[i] ?? '');
    });
    return xhrUpload(`/admin/inspections/${e(inspectionId)}/photos`, f, csrf, onProgress);
  },
  deleteInspectionPhoto: (photoId) => request('DELETE', `/admin/inspection-photos/${e(photoId)}`),

  listAudit: (q) => request('GET', `/admin/audit-logs${qs({ projectId: q.projectId, limit: q.limit })}`),
  getDashboardSummary: () => request('GET', '/admin/dashboard/summary'),
};

const AdminApiContext = createContext<AdminApi>(httpAdminApi);
export const AdminApiProvider = AdminApiContext.Provider;
export const useAdminApi = (): AdminApi => useContext(AdminApiContext);
