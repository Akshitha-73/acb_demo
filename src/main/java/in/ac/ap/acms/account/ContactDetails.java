package in.ac.ap.acms.account;

import in.ac.ap.acms.registration.FieldReader;

import java.util.Map;

/** Both may be empty. */
record ContactDetails(String email, String phone) {
    static ContactDetails read(FieldReader form, Map<String, Object> data) {
        String email = form.text("email", data.get("email"), false, 200), phone = form.text("phone", data.get("phone"), false, 20);
        if (email != null && !email.matches("[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+")) form.errors.put("email", "bad_email");
        if (phone != null && (!phone.matches("\\+?[0-9 -]+") || phone.replaceAll("\\D", "").length() < 6)) form.errors.put("phone", "bad_phone");
        return new ContactDetails(email, phone);
    }
}
