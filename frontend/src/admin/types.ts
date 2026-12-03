/** Admin API contracts. Field names mirror the backend DTOs (see docs/phase-4g-rca.md §3). */
import type { Inspection, InspectionStage, Photo, Report, ReportListItem, Stage } from '../api/types';

export type { Inspection, InspectionStage, Photo, Report, ReportListItem, Stage };

export type ProjectStatus = 'PLANNED' | 'ACTIVE' | 'ON_HOLD' | 'COMPLETED';
export type StageStatus = 'UPCOMING' | 'IN_PROGRESS' | 'COMPLETED';
export const PROJECT_STATUSES: ProjectStatus[] = ['PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED'];
export const STAGE_STATUSES: StageStatus[] = ['UPCOMING', 'IN_PROGRESS', 'COMPLETED'];
export const INSPECTION_STAGES: InspectionStage[] = ['FOUNDATION', 'REINFORCEMENT', 'CONCRETE_WORK', 'MASONRY', 'PLUMBING', 'ELECTRICAL'];

export interface Customer {
  id: string;
  fullName: string;
  email: string;
  phone: string | null;
  active: boolean;
  mustChangePassword: boolean;
  projectCount: number;
  createdAt: string;
}

export interface Paged<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

export interface CustomerWithPassword {
  customer: Customer;
  temporaryPassword: string;
}

export interface AdminProject {
  id: string;
  customerId: string;
  customerName: string;
  projectName: string;
  projectLocation: string;
  projectType: string | null;
  builtUpAreaSqft: number | null;
  startDate: string | null;
  expectedCompletionDate: string | null;
  status: ProjectStatus;
  progressPercentage: number;
  viewingHours: { start: string; end: string; timezone: string };
  createdAt: string;
}

export interface ProjectInput {
  customerId: string;
  projectName: string;
  projectLocation: string;
  projectType?: string | null;
  builtUpAreaSqft?: number | null;
  startDate?: string | null;
  expectedCompletionDate?: string | null;
  status?: ProjectStatus;
  progressPercentage?: number;
  viewingStart?: string;
  viewingEnd?: string;
  timezone?: string;
}

export interface UploadResult {
  fileName: string;
  status: 'CREATED' | 'REJECTED' | 'FAILED';
  reason: string | null;
}

export interface UploadResponse {
  created: number;
  rejected: number;
  results: UploadResult[];
}

export interface PhotoUploadInput {
  files: File[];
  captions: string[];
  photoDate: string;
  stageId?: string;
  takenAt?: string;
}

export interface ReportInput {
  reportDate?: string;
  workCompleted: string[];
  manpower: { role: string; headcount: number }[];
  materials: { material: string; quantity: number; unit: string }[];
  siteProgressSummary: string | null;
  progressPercentage: number;
  nextDayPlan: string[];
  remarks: string | null;
}

export interface InspectionInput {
  status: StageStatus;
  inspectionDate: string | null;
  inspectedBy: string | null;
  remarks: string | null;
}

export interface ChecklistInput {
  item: string;
  isCompleted: boolean;
  remarks: string | null;
}

export interface ChecklistItem {
  id: string;
  item: string;
  isCompleted: boolean;
  remarks: string | null;
}

/** GET /api/admin/dashboard/summary — whole-system totals (counts only). */
export interface DashboardSummary {
  totalPhotos: number;
  totalReports: number;
  pendingInspections: number;
  completedInspections: number;
}

export interface AuditRow {
  id: number;
  actorId: string | null;
  actorRole: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  projectId: string | null;
  details: Record<string, unknown>;
  ipAddress: string | null;
  createdAt: string;
}

export interface CustomerQuery {
  q?: string;
  page?: number;
  size?: number;
}

export interface ProjectQuery extends CustomerQuery {
  customerId?: string;
  status?: ProjectStatus;
}
