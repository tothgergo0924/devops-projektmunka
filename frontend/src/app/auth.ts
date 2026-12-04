import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Observable, catchError, map, throwError } from 'rxjs';

// sessionStorage entries: the Base64 credentials and the username.
const STORED_BASIC = 'kiadasfigyelo.basic';
const STORED_NAME = 'kiadasfigyelo.name';

/** "user:password" in Base64, as HTTP Basic expects it (UTF-8, so accented passwords work too). */
export function basicToken(username: string, password: string): string {
  let binary = '';
  for (const byte of new TextEncoder().encode(`${username}:${password}`)) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary);
}

/**
 * The backend uses HTTP Basic authentication. The credentials are kept in sessionStorage, so a
 * page refresh keeps the user logged in, and closing the tab logs them out.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly token = signal<string | null>(sessionStorage.getItem(STORED_BASIC));
  readonly username = signal<string | null>(sessionStorage.getItem(STORED_NAME));
  readonly loggedIn = computed(() => this.token() !== null);

  header(): string | null {
    const token = this.token();
    return token === null ? null : `Basic ${token}`;
  }

  /** Checks the credentials with GET /api/me; keeps them only if they work. */
  login(username: string, password: string): Observable<void> {
    this.store(basicToken(username, password), username);
    return this.http.get('/api/me').pipe(
      map(() => undefined),
      catchError((error: unknown) => {
        this.logout();
        return throwError(() => error);
      }),
    );
  }

  logout(): void {
    sessionStorage.removeItem(STORED_BASIC);
    sessionStorage.removeItem(STORED_NAME);
    this.token.set(null);
    this.username.set(null);
  }

  private store(token: string, username: string): void {
    sessionStorage.setItem(STORED_BASIC, token);
    sessionStorage.setItem(STORED_NAME, username);
    this.token.set(token);
    this.username.set(username);
  }
}

/** Adds the Authorization header to API calls; on 401 (e.g. expired session) goes to the login page. */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  const header = auth.header();
  const authorized =
    header !== null && request.url.startsWith('/api/')
      ? request.clone({ setHeaders: { Authorization: header } })
      : request;
  return next(authorized).pipe(
    catchError((error: unknown) => {
      if (error instanceof HttpErrorResponse && error.status === 401 && !request.url.endsWith('/api/me')) {
        auth.logout();
        void router.navigate(['/belepes']);
      }
      return throwError(() => error);
    }),
  );
};

export const authGuard: CanActivateFn = () =>
  inject(AuthService).loggedIn() ? true : inject(Router).createUrlTree(['/belepes']);
