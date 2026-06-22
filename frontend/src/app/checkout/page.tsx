'use client';

import { useEffect, useState, FormEvent } from 'react';
import { useRouter } from 'next/navigation';
import { authStore } from '@/lib/auth-store';
import { api } from '@/lib/api';

export default function CheckoutPage() {
  const router = useRouter();
  const [user, setUser] = useState<any>(null);
  const [amount, setAmount] = useState('99.99');
  const [currency, setCurrency] = useState('USD');
  const [productName, setProductName] = useState('Test Product');
  const [status, setStatus] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    const state = authStore.getState();
    if (!state.isAuthenticated) { router.push('/'); return; }
    setUser(state.user);
  }, []);

  async function handleCreateOrder(e: FormEvent) {
    e.preventDefault();
    setError('');
    setStatus('');
    setLoading(true);

    try {
      // Step 1: Create order
      const order = await api.post<{ orderId: string; orderNumber: string }>('/orders', {
        subtotal: amount,
        total: amount,
        currency,
        deviceFingerprint: navigator.userAgent,
        items: [{ productId: 'TEST-001', productName, quantity: 1, unitPrice: amount }],
      });

      setStatus(`Order ${order.orderNumber} created! Redirecting to payment...`);

      // Step 2: Create payment session (Stripe)
      const payment = await api.post<{ clientSecret: string; ephemeralToken: string }>(
        `/payments/create-session`,
        { orderId: order.orderId, amount, currency }
      );

      // In a full implementation, this would render Stripe Elements
      // and confirm the payment. For now, simulate capture.
      await new Promise((r) => setTimeout(r, 2000));

      const capture = await api.post<{ transactionId: string; status: string; signedReceiptJws: string }>(
        `/payments/capture`,
        { orderId: order.orderId, ephemeralToken: payment.ephemeralToken, amount, currency }
      );

      setStatus(`Payment ${capture.status}! Transaction: ${capture.transactionId}`);
    } catch (err: any) {
      setError(err.message || 'Payment failed');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div>
      <nav className="navbar">
        <span className="logo">Payment Gateway</span>
        <span className="user-info">{user?.email}</span>
        <button className="btn" onClick={() => router.push('/dashboard')} style={{ fontSize: 14 }}>
          ← Back
        </button>
      </nav>

      <div className="page-container">
        <div className="card">
          <div className="header">
            <h1>💳 Checkout</h1>
            <p>Test Mode — No real charges</p>
          </div>

          {error && <div className="error-message">{error}</div>}
          {status && <div className="success-message">{status}</div>}

          <form onSubmit={handleCreateOrder}>
            <div className="input-group">
              <label>Product</label>
              <input type="text" value={productName} onChange={(e) => setProductName(e.target.value)} />
            </div>
            <div className="input-group">
              <label>Amount</label>
              <input type="number" step="0.01" min="0.50" value={amount} onChange={(e) => setAmount(e.target.value)} />
            </div>
            <div className="input-group">
              <label>Currency</label>
              <select value={currency} onChange={(e) => setCurrency(e.target.value)}
                style={{ width: '100%', padding: '11px 14px', border: '1.5px solid var(--border)', borderRadius: 8, fontSize: 15 }}>
                <option value="USD">USD</option>
                <option value="EUR">EUR</option>
                <option value="GBP">GBP</option>
                <option value="VND">VND</option>
              </select>
            </div>

            <div className="card" style={{ background: '#fefce8', border: '1px solid #fde68a', marginBottom: 20, padding: 16 }}>
              <p style={{ fontSize: 13, margin: 0 }}>
                🎭 <strong>Mock Payment Mode</strong> — No Stripe account needed<br />
                <span style={{ color: 'var(--text-muted)' }}>
                All cryptographic operations (JWT signing, receipt JWS, envelope encryption) work exactly the same as production.
                </span>
              </p>
            </div>

            <button type="submit" className="btn btn-primary" style={{ width: '100%' }} disabled={loading}>
              {loading ? 'Processing...' : `Pay ${currency} ${amount}`}
            </button>
          </form>
        </div>

        <p style={{ textAlign: 'center', color: 'var(--text-muted)', fontSize: 12, marginTop: 24 }}>
          ⚠️ TEST MODE — Stripe test environment. No real PANs processed.
        </p>
      </div>
    </div>
  );
}
