package com.mikrolink.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.mikrolink.app.net.ConnectionManager;
import com.mikrolink.app.net.ErrorText;
import com.mikrolink.app.net.RouterOsException;
import com.mikrolink.app.net.RouterSnapshot;
import com.mikrolink.app.net.SessionManager;

/** First screen: IP, username, password, API port. Credentials are saved only after a real successful login. */
public class LoginActivity extends Activity {
    public static final String EXTRA_EDIT = "edit";   // true = don't auto-login (after logout / auth error)

    private TextInputEditText etHost, etUser, etPass, etPort;
    private SwitchMaterial swTls;
    private CheckBox cbTrustAll, cbRemember;
    private View boxTrustAll;
    private TextView tvError;
    private Button btnLogin;
    private ProgressBar progress;
    private SessionManager session;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(10, 28, 61));
        setContentView(R.layout.activity_login);

        etHost = findViewById(R.id.etHost);
        etUser = findViewById(R.id.etUsername);
        etPass = findViewById(R.id.etPassword);
        etPort = findViewById(R.id.etPort);
        swTls = findViewById(R.id.swTls);
        cbTrustAll = findViewById(R.id.cbTrustAll);
        cbRemember = findViewById(R.id.cbRemember);
        boxTrustAll = findViewById(R.id.boxTrustAll);
        tvError = findViewById(R.id.tvLoginError);
        btnLogin = findViewById(R.id.btnLogin);
        progress = findViewById(R.id.progress);
        session = new SessionManager(this);

        SessionManager.Params saved = session.load();
        etHost.setText(saved.host);
        etUser.setText(saved.username);
        etPass.setText(saved.password);
        etPort.setText(String.valueOf(saved.port));
        swTls.setChecked(saved.tls);
        cbTrustAll.setChecked(saved.trustAll);
        cbRemember.setChecked(saved.remember);
        boxTrustAll.setVisibility(saved.tls ? View.VISIBLE : View.GONE);

        swTls.setOnCheckedChangeListener((b, on) -> {
            boxTrustAll.setVisibility(on ? View.VISIBLE : View.GONE);
            String p = String.valueOf(etPort.getText()).trim();
            // switch the default port only if the user has not typed a custom one
            if (on && (p.isEmpty() || p.equals("8728"))) etPort.setText("8729");
            if (!on && (p.isEmpty() || p.equals("8729"))) etPort.setText("8728");
        });
        etPort.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE) { attemptLogin(); return true; }
            return false;
        });
        btnLogin.setOnClickListener(v -> attemptLogin());

        // Returning user who chose "remember me": reconnect automatically unless they came here to edit.
        if (!getIntent().getBooleanExtra(EXTRA_EDIT, false) && session.hasSavedLogin()) {
            attemptLogin();
        }
    }

    private void attemptLogin() {
        if (busy) return;
        String host = text(etHost);
        String user = text(etUser);
        String pass = etPass.getText() == null ? "" : etPass.getText().toString();
        int port;
        try { port = Integer.parseInt(text(etPort)); } catch (NumberFormatException e) { port = -1; }

        if (host.isEmpty()) { showError(getString(R.string.login_err_host_empty)); return; }
        if (port < 1 || port > 65535) { showError(getString(R.string.login_err_port_invalid)); return; }
        if (user.isEmpty()) { showError(getString(R.string.login_err_user_empty)); return; }

        final SessionManager.Params p = new SessionManager.Params();
        p.host = host; p.port = port; p.username = user; p.password = pass;
        p.tls = swTls.isChecked();
        p.trustAll = p.tls && cbTrustAll.isChecked();
        p.remember = cbRemember.isChecked();

        setBusy(true);
        ConnectionManager.get().connect(p, new ConnectionManager.Callback<RouterSnapshot>() {
            @Override public void onSuccess(RouterSnapshot s) {
                if (isFinishing() || isDestroyed()) return;
                session.save(p);                       // only after real authentication succeeded
                startActivity(new Intent(LoginActivity.this, MainActivity.class));
                finish();
            }
            @Override public void onError(RouterOsException e) {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                showError(ErrorText.of(LoginActivity.this, e));
            }
        });
    }

    private void setBusy(boolean b) {
        busy = b;
        btnLogin.setEnabled(!b);
        btnLogin.setText(b ? R.string.login_connecting : R.string.login_button);
        progress.setVisibility(b ? View.VISIBLE : View.GONE);
        if (b) tvError.setVisibility(View.GONE);
    }

    private void showError(String msg) {
        tvError.setText(msg);
        tvError.setVisibility(View.VISIBLE);
    }

    private static String text(TextInputEditText t) {
        return t.getText() == null ? "" : t.getText().toString().trim();
    }
}
