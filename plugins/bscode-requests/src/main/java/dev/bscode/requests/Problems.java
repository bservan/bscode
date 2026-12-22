package dev.bscode.requests;

import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Errors;

/** What went wrong, in a sentence: certificate problems named plainly, the rest through the kit's {@link Errors}. */
final class Problems {
    private static final Messages MSG = Messages.of(Problems.class);

    private Problems() {
    }

    static String describe(Throwable error) {
        Throwable e = error;
        while ((e instanceof CompletionException || e instanceof ExecutionException) && e.getCause() != null) {
            e = e.getCause();
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CertPathBuilderException || t instanceof CertPathValidatorException) {
                return MSG.get("requests.error.certificate");
            }
            if (t instanceof CertificateException) {
                String m = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
                if (m.contains("no name matching") || m.contains("no subject alternative")) {
                    return MSG.get("requests.error.certificateName");
                }
                return MSG.get("requests.error.certificate");
            }
        }
        return Errors.describe(e);
    }
}
