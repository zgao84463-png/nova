package com.shortdrama.service.impl;

import com.shortdrama.service.PaymentFailureCodes;
import com.shortdrama.service.StripeFailureReasons;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.model.checkout.Session;
import com.stripe.param.*;
import com.stripe.param.checkout.SessionRetrieveParams;
import java.util.*;
import static com.shortdrama.service.impl.StripeMonitorReader.fields;

/** Trace one server-selected order, never a caller-supplied Stripe object or a guessed customer/time match. */
final class StripeOrderEvidence {
    private final String site, orderId, customer, checkout, invoice, intent;
    private final boolean live;

    StripeOrderEvidence(String site, String orderId, String customer, String checkout, String invoice, String intent, boolean live) {
        this.site = site;
        this.orderId = orderId;
        this.customer = customer;
        this.checkout = checkout;
        this.invoice = invoice;
        this.intent = intent;
        this.live = live;
    }

    String scope() { return String.join("/", site, orderId, customer, checkout, invoice, intent); }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Stripe object is not bound to this order");
    }

    private void check(Boolean mode, String owner) {
        require(Boolean.valueOf(live).equals(mode) && customer.equals(owner));
    }

    private PaymentIntent invoiceIntent(StripeClient client, String id) throws StripeException {
        require(id.matches("in_[A-Za-z0-9]+"));
        StripeCollection<InvoicePayment> page = client.v1().invoicePayments().list(InvoicePaymentListParams.builder()
            .setInvoice(id).setLimit(10L).addExpand("data.payment.payment_intent").build());
        // Prefer the actual paid payment. Don't substitute an unrelated or ambiguous payment.
        List<InvoicePayment> matches = new ArrayList<>();
        for (InvoicePayment p : page.getData()) {
            require(id.equals(p.getInvoice()) && Boolean.valueOf(live).equals(p.getLivemode()));
            if (p.getPayment() != null && p.getPayment().getPaymentIntent() != null) matches.add(p);
        }
        if (matches.isEmpty()) return null;
        if (matches.size()>1) matches.removeIf(p -> !"paid".equals(p.getStatus()));
        require(matches.size()==1 && !Boolean.TRUE.equals(page.getHasMore()));
        InvoicePayment.Payment payment = matches.get(0).getPayment();
        return payment.getPaymentIntentObject() != null ? payment.getPaymentIntentObject()
            : paymentIntent(client, payment.getPaymentIntent());
    }

    private PaymentIntent paymentIntent(StripeClient client, String id) throws StripeException {
        require(id.matches("pi_[a-zA-Z0-9]+"));
        PaymentIntent pi = client.v1().paymentIntents().retrieve(id);
        require(id.equals(pi.getId()));
        return pi;
    }

    private PaymentIntent resolve(StripeClient client) throws StripeException {
        if (!intent.isEmpty()) return paymentIntent(client, intent);
        if (!invoice.isEmpty()) return invoiceIntent(client, invoice);
        if (checkout.isEmpty()) return null;
        require(checkout.matches("cs_[a-zA-Z0-9_]+"));
        Session session = client.v1().checkout().sessions().retrieve(checkout, SessionRetrieveParams.builder()
            .addExpand("payment_intent").build());
        check(session.getLivemode(), session.getCustomer());
        require(checkout.equals(session.getId()) && orderId.equals(session.getClientReferenceId()));
        if (session.getPaymentIntentObject()!=null) return session.getPaymentIntentObject();
        if (session.getPaymentIntent()!=null) return paymentIntent(client, session.getPaymentIntent());
        return session.getInvoice()==null ? null : invoiceIntent(client, session.getInvoice());
    }

    Map<String,Object> read(StripeClient client) throws StripeException {
        require(customer.matches("cus_[A-Za-z0-9]+"));
        PaymentIntent pi = resolve(client);
        if (pi == null) return fields("unlinked", true);
        check(pi.getLivemode(), pi.getCustomer());
        String id=pi.getId();
        require(id!=null && id.matches("pi_[A-Za-z0-9]+"));
        StripeCollection<Charge> charges = client.v1().charges().list(ChargeListParams.builder()
            .setPaymentIntent(id).setLimit(10L).build());
        List<Map<String,Object>> failed=new ArrayList<>(), disputes=new ArrayList<>(), history=new ArrayList<>();
        StripeError last=pi.getLastPaymentError();
        boolean disputed=false;
        for (Charge ch : charges.getData()) {
            check(ch.getLivemode(),ch.getCustomer());
            require(id.equals(ch.getPaymentIntent()));
            history.add(transaction(ch));
            disputed |= Boolean.TRUE.equals(ch.getDisputed());
            if (!"failed".equals(ch.getStatus())) continue;
            Charge.Outcome outcome=ch.getOutcome();
            String code=StripeFailureReasons.token(ch.getFailureCode());
            String cause=StripeFailureReasons.token(outcome==null ? null : outcome.getReason());
            String bank=StripeFailureReasons.token(outcome==null ? null : outcome.getNetworkDeclineCode());
            String decline=last!=null && ch.getId()!=null && (ch.getId().equals(last.getCharge()) ||
                (last.getCharge()==null && ch.getId().equals(pi.getLatestCharge()))) ? StripeFailureReasons.token(last.getDeclineCode()) : "";
            if (cause.isEmpty()) cause=decline.isEmpty() ? code : decline;
            failed.add(fields("at",ch.getCreated(),"type",outcome==null ? null : outcome.getType(),
                "code",cause,"label",PaymentFailureCodes.name(cause),"decline",decline,"networkCode",bank));
        }
        if (failed.isEmpty() && last!=null && last.getCharge()==null) {
            String cause=StripeFailureReasons.token(last.getDeclineCode());
            if (cause.isEmpty()) cause=StripeFailureReasons.token(last.getCode());
            failed.add(fields("code",cause,"label",PaymentFailureCodes.name(cause),
                "networkCode",StripeFailureReasons.token(last.getNetworkDeclineCode()),"type","payment_error"));
        }
        Map<String,Object> out=fields("payment",id,"status",pi.getStatus(),"failed",failed,"history",history,
            "invoice",publicId(invoice,"in"),
            "more",charges.getHasMore(),"disputes",disputes);
        if (disputed || Boolean.TRUE.equals(charges.getHasMore())) {
            try {
                StripeCollection<Dispute> page=client.v1().disputes().list(DisputeListParams.builder()
                    .setPaymentIntent(id).setLimit(10L).build());
                for (Dispute d:page.getData()) {
                    require(id.equals(d.getPaymentIntent()) && Boolean.valueOf(live).equals(d.getLivemode()));
                    disputes.add(dispute(d));
                }
                if (Boolean.TRUE.equals(page.getHasMore())) out.put("moreDisputes",true);
                if (disputed && disputes.isEmpty()) out.put("disputeError","unavailable");
            } catch (StripeException ex) {
                out.put("disputeError",StripeMonitorReader.problem(ex));
            }
        }
        return out;
    }

    static Map<String,Object> dispute(Dispute d) {
        Dispute.PaymentMethodDetails.Card card=d.getPaymentMethodDetails()==null ? null : d.getPaymentMethodDetails().getCard();
        String reason=StripeFailureReasons.token(card==null ? null : card.getNetworkReasonCode());
        if (reason.isEmpty()) reason=StripeFailureReasons.token(d.getNetworkReasonCode());
        Dispute.EvidenceDetails evidence=d.getEvidenceDetails();
        return fields("status",d.getStatus(),"created",d.getCreated(),
            "due",evidence==null ? null : evidence.getDueBy(),
            "hasEvidence",evidence==null ? null : evidence.getHasEvidence(),
            "pastDue",evidence==null ? null : evidence.getPastDue(),
            "submissions",evidence==null ? null : evidence.getSubmissionCount(),
            "amount",d.getAmount(),"currency",d.getCurrency(),"reason",d.getReason(),
            "network",card==null ? null : StripeFailureReasons.token(card.getNetwork()),"networkCode",reason,
            "payment",publicId(d.getPaymentIntent(),"pi"),"dispute",publicId(d.getId(),"du|dp"));
    }

    /** Allowlisted diagnostic fields only. Never expose evidence text, files, customer or card identifiers. */
    private static Map<String,Object> transaction(Charge ch) {
        Charge.Outcome o=ch.getOutcome();
        Charge.PaymentMethodDetails pm=ch.getPaymentMethodDetails();
        Charge.PaymentMethodDetails.Card card=pm==null?null:pm.getCard();
        Charge.PaymentMethodDetails.Card.ThreeDSecure auth=card==null?null:card.getThreeDSecure();
        String reason=StripeFailureReasons.token(o==null?null:o.getReason());
        if (reason.isEmpty()) reason=StripeFailureReasons.token(ch.getFailureCode());
        String network=StripeFailureReasons.token(o==null?null:o.getNetworkDeclineCode());
        return fields("at",ch.getCreated(),"status",ch.getStatus(),"amount",ch.getAmount(),
            "captured",ch.getAmountCaptured(),"refunded",ch.getAmountRefunded(),"currency",ch.getCurrency(),
            "method",pm==null?null:pm.getType(),"brand",card==null?null:card.getBrand(),
            "wallet",card==null || card.getWallet()==null?null:card.getWallet().getType(),
            "auth",auth==null?null:auth.getResult(),"authVersion",auth==null?null:auth.getVersion(),
            "type",o==null?null:o.getType(),"risk",o==null?null:o.getRiskLevel(),
            "networkStatus",o==null?null:o.getNetworkStatus(),"networkCode",network,
            "advice",o==null?null:o.getAdviceCode(),"networkAdvice",o==null?null:o.getNetworkAdviceCode(),
            "reason",reason,"label",PaymentFailureCodes.name(reason));
    }

    static Map<String,Object> record(StripeClient client, String object, boolean live) throws StripeException {
        Map<String,Object> result = new LinkedHashMap<>();
        Charge charge;
        if (object.matches("(?:du|dp)_[a-zA-Z0-9]+")) {
            Dispute d=client.v1().disputes().retrieve(object, DisputeRetrieveParams.builder().addExpand("charge").build());
            require(object.equals(d.getId()) && Boolean.valueOf(live).equals(d.getLivemode()));
            result.put("dispute",dispute(d));
            List<Map<String,Object>> movements=new ArrayList<>();
            if (d.getBalanceTransactions()!=null) for (BalanceTransaction b:d.getBalanceTransactions()) {
                movements.add(fields("at",b.getCreated(),"currency",b.getCurrency(),"amount",b.getAmount(),
                    "fee",b.getFee(),"net",b.getNet(),"status",b.getStatus()));
            }
            result.put("movements",movements);
            charge=d.getChargeObject();
            if (charge==null && publicId(d.getCharge(),"ch")!=null) charge=client.v1().charges().retrieve(d.getCharge());
            if (charge==null) return result;
            require(charge.getId()!=null && charge.getId().equals(d.getCharge()) &&
                (d.getPaymentIntent()==null || d.getPaymentIntent().equals(charge.getPaymentIntent())));
        } else {
            require(object.matches("ch_[a-zA-Z0-9]+"));
            charge=client.v1().charges().retrieve(object);
            require(object.equals(charge.getId()));
        }
        require(Boolean.valueOf(live).equals(charge.getLivemode()));
        result.put("charge",transaction(charge));
        String pi=publicId(charge.getPaymentIntent(),"pi");
        if (pi==null) return result;
        result.put("payment",pi);
        try {
            StripeCollection<InvoicePayment> matches=client.v1().invoicePayments().list(InvoicePaymentListParams.builder()
                .setLimit(2L).setPayment(InvoicePaymentListParams.Payment.builder()
                    .setType(InvoicePaymentListParams.Payment.Type.PAYMENT_INTENT).setPaymentIntent(pi).build())
                .addExpand("data.invoice").build());
            if (matches.getData().isEmpty()) return result;
            if (matches.getData().size()!=1 || Boolean.TRUE.equals(matches.getHasMore())) {
                result.put("invoiceError","ambiguous_invoice");
                return result;
            }
            InvoicePayment payment=matches.getData().get(0);
            require(Boolean.valueOf(live).equals(payment.getLivemode()) && payment.getPayment()!=null &&
                pi.equals(payment.getPayment().getPaymentIntent()));
            Invoice invoice=payment.getInvoiceObject();
            if (invoice==null && publicId(payment.getInvoice(),"in")!=null)
                invoice=client.v1().invoices().retrieve(payment.getInvoice());
            require(invoice!=null && publicId(invoice.getId(),"in")!=null && invoice.getId().equals(payment.getInvoice())
                && Boolean.valueOf(live).equals(invoice.getLivemode()) && charge.getCustomer()!=null
                && charge.getCustomer().equals(invoice.getCustomer()));
            result.put("invoice",fields("id",invoice.getId(),"at",invoice.getCreated(),"type",invoice.getBillingReason(),
                "currency",invoice.getCurrency(),"status",invoice.getStatus(),"due",invoice.getAmountDue(),"paid",invoice.getAmountPaid()));
        } catch (StripeException ex) {
            result.put("invoiceError",StripeMonitorReader.problem(ex));
        }
        return result;
    }

    private static String publicId(String id,String prefix) {
        return id!=null && id.matches("(?:"+prefix+")_[a-zA-Z0-9]+") ? id : null;
    }
}
