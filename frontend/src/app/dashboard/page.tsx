'use client';

import { useEffect, useState } from 'react';
import { useRouter } from 'next/navigation';
import { authStore } from '@/lib/auth-store';
import { api, clearTokens } from '@/lib/api';

export default function DashboardPage() {
  const router = useRouter();
  const [user, setUser] = useState<any>(null);
  const [orders, setOrders] = useState<any[]>([]);

  useEffect(() => {
    const state = authStore.getState();
    if (!state.isAuthenticated && !state.isLoading) {
      router.push('/');
      return;
    }
    setUser(state.user);

    // Load orders
    api.get('/orders').then(setOrders).catch(() => {});
  }, []);

  async function handleLogout() {
    await api.post('/auth/logout');
    clearTokens();
    authStore.clearUser();
    router.push('/');
  }

  return (
    <div>
      <nav className="navbar">
        <span className="logo">Payment Gateway</span>
        <span className="user-info">{user?.email}</span>
      </nav>

      <div style={{ maxWidth: 800, margin: '40px auto', padding: '0 20px' }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
          <h2 style={{ margin: 0 }}>Dashboard</h2>
          <div style={{ display: 'flex', gap: 12 }}>
            <button className="btn btn-primary" onClick={() => router.push('/checkout')}>
              New Checkout
            </button>
            <button className="btn btn-danger" onClick={handleLogout}>
              Logout
            </button>
          </div>
        </div>

        <div className="card" style={{ marginBottom: 20 }}>
          <h3>Your Orders</h3>
          {orders.length === 0 ? (
            <p style={{ color: 'var(--text-muted)' }}>No orders yet. Start a checkout to create one.</p>
          ) : (
            <table style={{ width: '100%', borderCollapse: 'collapse' }}>
              <thead>
                <tr style={{ borderBottom: '1px solid var(--border)' }}>
                  <th style={{ textAlign: 'left', padding: 8 }}>Order #</th>
                  <th style={{ textAlign: 'left', padding: 8 }}>Status</th>
                  <th style={{ textAlign: 'right', padding: 8 }}>Amount</th>
                  <th style={{ textAlign: 'right', padding: 8 }}>Date</th>
                </tr>
              </thead>
              <tbody>
                {orders.map((o: any) => (
                  <tr key={o.orderId} style={{ borderBottom: '1px solid var(--border)' }}>
                    <td style={{ padding: 8 }}>{o.orderNumber}</td>
                    <td style={{ padding: 8 }}>{o.status}</td>
                    <td style={{ textAlign: 'right', padding: 8 }}>{o.currency} {o.total}</td>
                    <td style={{ textAlign: 'right', padding: 8, fontSize: 13, color: 'var(--text-muted)' }}>
                      {new Date(o.createdAt).toLocaleDateString()}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </div>
    </div>
  );
}
