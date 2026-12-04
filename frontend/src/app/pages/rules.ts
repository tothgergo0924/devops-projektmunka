import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, Category, Rule } from '../api';

/** Categories and keyword rules. Every change re-categorizes the existing transactions. */
@Component({
  selector: 'app-rules',
  imports: [FormsModule],
  template: `
    <section class="card">
      <h1>Kategóriák</h1>
      <form class="row" (ngSubmit)="addCategory()">
        <input name="name" [(ngModel)]="newCategory" placeholder="Új kategória, pl. Élelmiszer" required />
        <button type="submit">Hozzáadás</button>
      </form>
      <ul class="chips">
        @for (c of categories(); track c.id) {
          <li>{{ c.name }} <button class="link" (click)="deleteCategory(c)" title="Törlés">✕</button></li>
        } @empty {
          <li class="hint">Még nincs kategória.</li>
        }
      </ul>
    </section>

    <section class="card">
      <h1>Szabályok</h1>
      <p class="hint">
        Ha a tétel leírása vagy partnere tartalmazza a kulcsszót (kis- és nagybetűtől függetlenül),
        a tétel a szabály kategóriájába kerül. Több illeszkedő szabálynál a kisebb prioritás nyer.
        A kézzel beállított kategóriát a szabályok nem írják felül.
      </p>
      <form class="row" (ngSubmit)="addRule()">
        <input name="keyword" [(ngModel)]="keyword" placeholder="Kulcsszó, pl. LIDL" required />
        <select name="category" [(ngModel)]="categoryId" required>
          <option [ngValue]="null" disabled>Kategória…</option>
          @for (c of categories(); track c.id) {
            <option [ngValue]="c.id">{{ c.name }}</option>
          }
        </select>
        <input name="priority" type="number" min="0" max="10000" [(ngModel)]="priority" title="Prioritás" />
        <button type="submit" [disabled]="categoryId === null">Hozzáadás</button>
      </form>
      @if (error()) {
        <p class="error">{{ error() }}</p>
      }
      <table>
        <thead><tr><th>Kulcsszó</th><th>Kategória</th><th class="num">Prioritás</th><th></th></tr></thead>
        <tbody>
          @for (r of rules(); track r.id) {
            <tr>
              <td>{{ r.keyword }}</td>
              <td>{{ r.categoryName }}</td>
              <td class="num">{{ r.priority }}</td>
              <td><button class="link" (click)="deleteRule(r)">Törlés</button></td>
            </tr>
          } @empty {
            <tr><td colspan="4">Még nincs szabály.</td></tr>
          }
        </tbody>
      </table>
    </section>
  `,
})
export class RulesPage implements OnInit {
  private readonly api = inject(Api);

  readonly categories = signal<Category[]>([]);
  readonly rules = signal<Rule[]>([]);
  readonly error = signal<string | null>(null);
  newCategory = '';
  keyword = '';
  categoryId: number | null = null;
  priority = 100;

  ngOnInit(): void {
    this.reload();
  }

  addCategory(): void {
    this.api.createCategory(this.newCategory).subscribe({
      next: () => {
        this.newCategory = '';
        this.reload();
      },
      error: (error: HttpErrorResponse) =>
        this.error.set(error.status === 409 ? 'Ilyen nevű kategória már van.' : 'A kategóriát nem sikerült menteni.'),
    });
  }

  deleteCategory(category: Category): void {
    this.api.deleteCategory(category.id).subscribe(() => this.reload());
  }

  addRule(): void {
    if (this.categoryId === null) {
      return;
    }
    this.api.createRule(this.keyword, this.categoryId, this.priority).subscribe({
      next: () => {
        this.keyword = '';
        this.reload();
      },
      error: () => this.error.set('A szabályt nem sikerült menteni.'),
    });
  }

  deleteRule(rule: Rule): void {
    this.api.deleteRule(rule.id).subscribe(() => this.reload());
  }

  private reload(): void {
    this.error.set(null);
    this.api.categories().subscribe((categories) => this.categories.set(categories));
    this.api.rules().subscribe((rules) => this.rules.set(rules));
  }
}
