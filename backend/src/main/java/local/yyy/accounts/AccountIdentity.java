package local.yyy.accounts;

import java.io.Serializable;
import java.security.Principal;

public record AccountIdentity(long id, String username) implements Principal, Serializable {
    @Override public String getName() { return username; }
}
