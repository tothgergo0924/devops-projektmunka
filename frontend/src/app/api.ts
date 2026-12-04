import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

/** The backend's REST API. Amounts arrive as strings ("-12345.00") so they stay exact. */

export type ImportStatus = 'UPLOADING' | 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'COMPLETED_WITH_ERRORS' | 'FAILED';

export interface ImportJob {
  id: number;
  fileName: string;
  status: ImportStatus;
  failure: string | null;
  partCount: number;
  nextPart: number;
  totalRows: number;
  importedRows: number;
  duplicateRows: number;
  errorRows: number;
  attempts: number;
  createdAt: string;
  finishedAt: string | null;
}

export interface ErrorLine {
  line: number;
  code: string;
}

export interface Category {
  id: number;
  name: string;
}

export interface Rule {
  id: number;
  keyword: string;
  categoryId: number;
  categoryName: string;
  priority: number;
}

export interface Transaction {
  id: number;
  date: string;
  amount: string;
  currency: string;
  description: string;
  partner: string;
  categoryId: number | null;
  categoryName: string | null;
  categoryManual: boolean;
}

export interface CurrencyTotal {
  currency: string;
  count: number;
  income: string;
  expense: string;
  net: string;
}

export interface CategoryTotal {
  category: string | null;
  currency: string;
  count: number;
  total: string;
}

export interface Summary {
  month: string;
  totals: CurrencyTotal[];
  categories: CategoryTotal[];
}

@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  register(username: string, password: string): Observable<void> {
    return this.http.post<void>('/api/auth/register', { username, password });
  }

  imports(): Observable<ImportJob[]> {
    return this.http.get<ImportJob[]>('/api/imports');
  }

  upload(file: File): Observable<ImportJob> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<ImportJob>('/api/imports', form);
  }

  importErrors(jobId: number): Observable<ErrorLine[]> {
    return this.http.get<ErrorLine[]>(`/api/imports/${jobId}/errors`);
  }

  months(): Observable<string[]> {
    return this.http.get<string[]>('/api/months');
  }

  transactions(month: string): Observable<Transaction[]> {
    return this.http.get<Transaction[]>('/api/transactions', { params: { month } });
  }

  setCategory(transactionId: number, categoryId: number | null): Observable<void> {
    return this.http.patch<void>(`/api/transactions/${transactionId}`, { categoryId });
  }

  categories(): Observable<Category[]> {
    return this.http.get<Category[]>('/api/categories');
  }

  createCategory(name: string): Observable<Category> {
    return this.http.post<Category>('/api/categories', { name });
  }

  deleteCategory(id: number): Observable<void> {
    return this.http.delete<void>(`/api/categories/${id}`);
  }

  rules(): Observable<Rule[]> {
    return this.http.get<Rule[]>('/api/rules');
  }

  createRule(keyword: string, categoryId: number, priority: number): Observable<Rule> {
    return this.http.post<Rule>('/api/rules', { keyword, categoryId, priority });
  }

  deleteRule(id: number): Observable<void> {
    return this.http.delete<void>(`/api/rules/${id}`);
  }

  summary(month: string): Observable<Summary> {
    return this.http.get<Summary>('/api/summary', { params: { month } });
  }
}
