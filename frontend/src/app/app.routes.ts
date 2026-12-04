import { Routes } from '@angular/router';
import { authGuard } from './auth';
import { ImportsPage } from './pages/imports';
import { LoginPage } from './pages/login';
import { RulesPage } from './pages/rules';
import { SummaryPage } from './pages/summary';
import { TransactionsPage } from './pages/transactions';

// The backend forwards these paths to index.html (SpaController), so they can be bookmarked.
export const routes: Routes = [
  { path: 'belepes', component: LoginPage, title: 'Belépés – Kiadásfigyelő' },
  { path: 'importok', component: ImportsPage, canActivate: [authGuard], title: 'Importok – Kiadásfigyelő' },
  { path: 'tetelek', component: TransactionsPage, canActivate: [authGuard], title: 'Tételek – Kiadásfigyelő' },
  { path: 'szabalyok', component: RulesPage, canActivate: [authGuard], title: 'Szabályok – Kiadásfigyelő' },
  { path: 'osszesito', component: SummaryPage, canActivate: [authGuard], title: 'Havi összesítő – Kiadásfigyelő' },
  { path: '', pathMatch: 'full', redirectTo: 'importok' },
  { path: '**', redirectTo: 'importok' },
];
