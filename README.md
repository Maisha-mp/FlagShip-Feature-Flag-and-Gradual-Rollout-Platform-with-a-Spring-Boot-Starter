# FlagShip

A feature-flag and gradual-rollout platform. A Spring Boot server stores the flags, a starter library evaluates them locally inside your application, and a web console lets teams change flags safely.

## Quick start

Requirements: Java 21, Maven 3.9 or later.

**1. Build everything (from the root)**

```powershell
mvn clean install
```

**2. Start the server on port 8080**

```powershell
$env:FLAGSHIP_SECURITY_ADMIN_PASSWORD = "choose-a-password"
$env:FLAGSHIP_INGEST_TOKEN = "choose-a-token"
mvn -pl flagship-server spring-boot:run
```

The admin password needs at least 8 characters and is only used on the first start. If you do not set it, the server generates one on first start (see its startup log). Without an ingest token, the server rejects usage data with 401.

**3. Create a project and a flag**

Open http://localhost:8080, log in as `admin`, create a project, then create a flag.

**4. Connect an application**

Add the starter to the application and set:

```properties
flagship.project=checkout-app
flagship.environment=PRODUCTION
flagship.server-url=http://localhost:8080
flagship.ingest-token=choose-a-token
```

**5. Evaluate a flag**

```java
import com.flagship.core.eval.EvaluationContext;
import com.flagship.starter.FlagClient;
import org.springframework.stereotype.Service;

@Service
public class CheckoutService {

    private final FlagClient flags;

    public CheckoutService(FlagClient flags) {
        this.flags = flags;
    }

    public boolean useNewCheckout(EvaluationContext context) {
        return flags.boolValue("new-checkout", context, false);
    }
}
```

The last argument is the default. It is returned when the flag is unknown, has another type, or no snapshot is loaded yet.

**6. Check it works**

- Application: `/actuator/flagship` shows the loaded flags and the sync status.
- Server: `/api/projects/{project}/flags/{flag}/experiment?env=PRODUCTION&goal=purchase` returns the experiment result.

## Starter settings

| Property | Default | Meaning |
|---|---|---|
| `flagship.project` | none | Project key to load flags for. |
| `flagship.environment` | `PRODUCTION` | Environment to evaluate. |
| `flagship.server-url` | `http://localhost:8080` | Server base URL. |
| `flagship.ingest-token` | none | Shared secret. Without it, usage sending stays off. |
| `flagship.poll-interval` | 30s | Snapshot refresh when push is on. |
| `flagship.push-enabled` | `true` | Listen to the server's push stream. |
| `flagship.cache-size` | 10000 | Evaluation results remembered. 0 turns the cache off. |
| `flagship.usage-enabled` | `true` | Report exposures and goals. |
| `flagship.snapshot-file` | `.flagship/snapshot.json` | Local copy used when the server is unreachable. |
| `flagship.enabled` | `true` | Switch the whole starter off. |

## Modules

| Module | Purpose |
|---|---|
| `flagship-core` | Model and evaluator. Plain Java, no framework. |
| `flagship-codec` | JSON reading and writing shared by server and starter. |
| `flagship-starter` | Spring Boot starter for applications. |
| `flagship-server` | API, web console, approval flow, usage tracking. |
| `flagship-demo` | Small application that uses the starter (port 8081). |

## Design choices

- **Local evaluation.** The starter keeps a snapshot and never waits for the server on a flag check.
- **Updates.** The server pushes changes. Polling is the fallback.
- **Privacy.** A user key leaves the application only as a SHA-256 hash.
- **Usage tracking.** It runs in the background with a bounded queue and never slows evaluation.
- **Rollouts.** SHA-256 bucketing keeps a user in a rollout when the percentage rises.

## Tests

```powershell
mvn clean install
```

Each module has its own tests. Experiment statistics are tested with fixed numbers. Bucketing is checked with one million user keys.