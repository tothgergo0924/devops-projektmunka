import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Observable, switchMap } from 'rxjs';
import { Api } from '../api';
import { AuthService } from '../auth';

@Component({
  selector: 'app-login',
  imports: [FormsModule],
  template: `
    <section class="card narrow">
      <h1>{{ registering() ? 'Regisztráció' : 'Belépés' }}</h1>
      <form (ngSubmit)="submit()">
        <label>
          Felhasználónév
          <input name="username" [(ngModel)]="username" required autocomplete="username" />
        </label>
        <label>
          Jelszó
          <input name="password" type="password" [(ngModel)]="password" required
                 [attr.autocomplete]="registering() ? 'new-password' : 'current-password'" />
        </label>
        @if (registering()) {
          <p class="hint">Felhasználónév: 3–50 karakter (betű, szám, pont, kötőjel, aláhúzás). Jelszó: legalább 8 karakter.</p>
        }
        @if (error()) {
          <p class="error">{{ error() }}</p>
        }
        <button type="submit" [disabled]="busy()">{{ registering() ? 'Regisztráció' : 'Belépés' }}</button>
      </form>
      <button class="link" type="button" (click)="toggle()">
        {{ registering() ? 'Van már fiókom, belépek' : 'Nincs még fiókom, regisztrálok' }}
      </button>
    </section>
  `,
})
export class LoginPage {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  username = '';
  password = '';
  readonly registering = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  toggle(): void {
    this.registering.update((value) => !value);
    this.error.set(null);
  }

  submit(): void {
    this.busy.set(true);
    this.error.set(null);
    const login = (): Observable<void> => this.auth.login(this.username, this.password);
    const flow = this.registering()
      ? this.api.register(this.username, this.password).pipe(switchMap(login))
      : login();
    flow.subscribe({
      next: () => void this.router.navigate(['/importok']),
      error: (error: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(
          error.status === 401
            ? 'Hibás felhasználónév vagy jelszó.'
            : error.status === 409
              ? 'Ez a felhasználónév már foglalt.'
              : error.status === 400
                ? 'Érvénytelen felhasználónév vagy túl rövid jelszó.'
                : 'Hiba történt, próbáld újra.',
        );
      },
    });
  }
}
