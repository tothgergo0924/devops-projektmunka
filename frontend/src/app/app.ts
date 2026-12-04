import { Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './auth';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header>
      <span class="brand">Kiadásfigyelő</span>
      @if (auth.loggedIn()) {
        <nav>
          <a routerLink="/importok" routerLinkActive="active">Importok</a>
          <a routerLink="/tetelek" routerLinkActive="active">Tételek</a>
          <a routerLink="/szabalyok" routerLinkActive="active">Kategóriák és szabályok</a>
          <a routerLink="/osszesito" routerLinkActive="active">Havi összesítő</a>
        </nav>
        <span class="user">
          {{ auth.username() }}
          <button class="link" (click)="logout()">Kilépés</button>
        </span>
      }
    </header>
    <main>
      <router-outlet />
    </main>
  `,
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  logout(): void {
    this.auth.logout();
    void this.router.navigate(['/belepes']);
  }
}
