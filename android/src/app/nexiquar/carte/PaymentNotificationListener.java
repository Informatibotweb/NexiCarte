package app.nexiquar.carte;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Ascolta SOLO se l'utente ha attivato esplicitamente «Rileva spese dalle
 *  notifiche» in NexiCarte e concesso l'accesso notifiche di sistema.
 *  Legge titolo/testo delle notifiche banca/Google Wallet, li analizza in
 *  locale (ExpenseParse) e mette l'eventuale spesa in coda cifrata Keystore
 *  in attesa di conferma. Google Wallet non espone importi via API:
 *  la notifica è l'unica fonte reale. Niente lascia il telefono. */
public class PaymentNotificationListener extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handle(sbn);
    }

    @Override
    public void onListenerConnected() {
        // Pagamento appena fatto e permesso appena concesso: guarda anche le
        // notifiche già presenti (dedupe per impronta nella coda).
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification sbn : active) handle(sbn);
        } catch (Exception ignored) {}
    }

    private void handle(StatusBarNotification sbn) {
        try {
            if (sbn == null || !PendingExpenses.enabled(this)) return;
            Notification n = sbn.getNotification();
            if (n == null || n.extras == null) return;
            Bundle ex = n.extras;
            String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
            String text = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
            if (text.isEmpty()) text = str(ex.getCharSequence(Notification.EXTRA_TEXT));
            String sub = str(ex.getCharSequence(Notification.EXTRA_SUB_TEXT));
            String all = (text + "\n" + sub).trim();
            ExpenseParse.Result r = ExpenseParse.parse(
                    sbn.getPackageName(), title, all);
            if (r != null) {
                PendingExpenses.add(this, sbn.getPackageName(), sbn.getPostTime(), r);
            }
        } catch (Exception ignored) {}
    }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }
}
