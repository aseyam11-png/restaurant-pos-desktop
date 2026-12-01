#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use std::{
    fs::{self, OpenOptions},
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::Mutex,
    time::Duration,
};

use rand::{rngs::OsRng, RngCore};
use reqwest::{Client, Method};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use tauri::{AppHandle, Manager, State};

const API_BASE_URL: &str = "http://127.0.0.1:17890";

#[derive(Clone)]
struct RuntimeDatabaseConfig {
    host: String,
    port: u16,
    database: String,
    runtime_username: String,
    runtime_password: String,
    migrator_username: String,
    migrator_password: String,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DatabaseConfigFile {
    host: String,
    port: u16,
    database: String,
    #[serde(default)]
    runtime_username: Option<String>,
    #[serde(default)]
    migrator_username: Option<String>,
    // Versioned OS-vault entries make two-secret updates atomic from the config's point of view.
    #[serde(default)]
    credential_version: Option<String>,
    // Read-only compatibility field for pre-role-split database.json files.
    #[serde(default)]
    username: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DatabaseConfigStatus {
    configured: bool,
    host: Option<String>,
    port: Option<u16>,
    database: Option<String>,
    runtime_username: Option<String>,
    migrator_username: Option<String>,
}

struct PosApiState {
    client: Client,
    token: String,
    child: Mutex<Option<Child>>,
    startup_error: Mutex<Option<String>>,
    database_config: Mutex<Option<RuntimeDatabaseConfig>>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ApiStatus {
    available: bool,
    message: String,
}

fn generate_local_token() -> String {
    let mut bytes = [0_u8; 32];
    OsRng.fill_bytes(&mut bytes);
    hex::encode(bytes)
}

fn bundled_java_path(resource_dir: &Path, is_windows: bool) -> PathBuf {
    let executable = if is_windows { "java.exe" } else { "java" };
    resource_dir.join("jre").join("bin").join(executable)
}

fn resolve_java_binary(resource_dir: &Path) -> Result<PathBuf, String> {
    let bundled = bundled_java_path(resource_dir, cfg!(windows));
    if bundled.is_file() {
        return Ok(bundled);
    }

    // Developer runs may use a locally installed Java runtime. Release builds
    // must never silently depend on a machine-wide Java installation.
    if cfg!(debug_assertions) {
        return Ok(std::env::var_os("POS_JAVA_BIN")
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from(if cfg!(windows) { "java.exe" } else { "java" })));
    }

    Err("The bundled Java 21 runtime is missing. Reinstall the application package.".to_string())
}

fn open_local_api_logs(app: &AppHandle) -> Result<(Stdio, Stdio), String> {
    const MAX_LOG_BYTES: u64 = 5 * 1024 * 1024;

    let log_directory = app.path().app_log_dir().map_err(|error| error.to_string())?;
    fs::create_dir_all(&log_directory).map_err(|error| format!("Could not create the local API log directory: {error}"))?;
    let log_path = log_directory.join("local-api.log");
    let previous_log_path = log_directory.join("local-api.log.1");

    if log_path.metadata().map(|metadata| metadata.len() > MAX_LOG_BYTES).unwrap_or(false) {
        if previous_log_path.exists() {
            fs::remove_file(&previous_log_path).map_err(|error| format!("Could not rotate the previous local API log: {error}"))?;
        }
        fs::rename(&log_path, &previous_log_path).map_err(|error| format!("Could not rotate the local API log: {error}"))?;
    }

    let stdout = OpenOptions::new()
        .create(true)
        .append(true)
        .open(&log_path)
        .map_err(|error| format!("Could not open the local API log file: {error}"))?;
    let stderr = stdout.try_clone().map_err(|error| format!("Could not duplicate the local API log handle: {error}"))?;
    Ok((Stdio::from(stdout), Stdio::from(stderr)))
}

fn start_local_api(
    app: &AppHandle,
    token: &str,
    database: &RuntimeDatabaseConfig,
) -> Result<Child, String> {
    let resource_dir = app.path().resource_dir().map_err(|error| error.to_string())?;
    let jar_path = resource_dir.join("restaurant-pos-local-api.jar");

    if !jar_path.is_file() {
        return Err("The packaged local API JAR is missing from the application resources.".to_string());
    }

    let java_binary = resolve_java_binary(&resource_dir)?;
    let (stdout, stderr) = open_local_api_logs(app)?;
    let app_data_directory = app.path().app_data_dir().map_err(|error| error.to_string())?;
    fs::create_dir_all(&app_data_directory)
        .map_err(|error| format!("Could not create the application data directory: {error}"))?;
    let license_path = app_data_directory.join("license.json");
    // A vendor key embedded at build time is authoritative in release builds.
    // Runtime environment overrides are accepted only for developer builds
    // where no vendor key has been compiled into the application.
    let license_public_key = option_env!("POS_LICENSE_PUBLIC_KEY")
        .map(str::to_string)
        .or_else(|| {
            if cfg!(debug_assertions) {
                std::env::var("POS_LICENSE_PUBLIC_KEY").ok()
            } else {
                None
            }
        })
        .unwrap_or_default();
    let license_enforcement = option_env!("POS_LICENSE_ENFORCE")
        .map(str::to_string)
        .or_else(|| {
            if cfg!(debug_assertions) {
                std::env::var("POS_LICENSE_ENFORCE").ok()
            } else {
                None
            }
        })
        .unwrap_or_else(|| "false".to_string());

    Command::new(java_binary)
        .arg("-jar")
        .arg(jar_path)
        .env("POS_BIND_ADDRESS", "127.0.0.1")
        .env("POS_LOCAL_API_PORT", "17890")
        .env("POS_LOCAL_TOKEN", token)
        .env("POS_LICENSE_FILE", license_path)
        .env("POS_LICENSE_PUBLIC_KEY", license_public_key)
        .env("POS_LICENSE_ENFORCE", license_enforcement)
        .env(
            "POS_DB_URL",
            format!("jdbc:postgresql://{}:{}/{}", database.host, database.port, database.database),
        )
        .env("POS_DB_USERNAME", &database.runtime_username)
        .env("POS_DB_PASSWORD", &database.runtime_password)
        .env("POS_RUNTIME_DB_USERNAME", &database.runtime_username)
        .env("POS_FLYWAY_USER", &database.migrator_username)
        .env("POS_FLYWAY_PASSWORD", &database.migrator_password)
        .env("POS_CURRENCY", std::env::var("POS_CURRENCY").unwrap_or_else(|_| "ILS".to_string()))
        .stdin(Stdio::null())
        .stdout(stdout)
        .stderr(stderr)
        .spawn()
        .map_err(|error| format!("Could not start the local API process: {error}"))
}

fn validate_database_config(
    host: &str,
    port: u16,
    database: &str,
    runtime_username: &str,
    runtime_password: &str,
    migrator_username: &str,
    migrator_password: &str,
) -> Result<RuntimeDatabaseConfig, String> {
    if !matches!(host, "localhost" | "127.0.0.1") {
        return Err("For this single-computer release, PostgreSQL must listen on localhost.".to_string());
    }
    if port == 0 {
        return Err("PostgreSQL port must be between 1 and 65535.".to_string());
    }
    let valid_identifier = |value: &str| {
        !value.is_empty()
            && value.len() <= 63
            && value.as_bytes()[0].is_ascii_alphabetic()
            && value.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
    };
    if !valid_identifier(database)
        || !valid_identifier(runtime_username)
        || !valid_identifier(migrator_username)
    {
        return Err("Database, runtime role, and migrator role must be valid PostgreSQL identifiers.".to_string());
    }
    if runtime_username == migrator_username {
        return Err("Runtime and migrator roles must be different PostgreSQL accounts.".to_string());
    }
    for (label, password) in [
        ("Runtime database password", runtime_password),
        ("Migrator database password", migrator_password),
    ] {
        if password.is_empty() || password.len() > 256 || password.contains('\0') {
            return Err(format!("{label} must contain 1 to 256 characters."));
        }
    }
    if runtime_password == migrator_password {
        return Err("Use separate passwords for runtime and migrator roles.".to_string());
    }
    Ok(RuntimeDatabaseConfig {
        host: host.to_string(),
        port,
        database: database.to_string(),
        runtime_username: runtime_username.to_string(),
        runtime_password: runtime_password.to_string(),
        migrator_username: migrator_username.to_string(),
        migrator_password: migrator_password.to_string(),
    })
}

fn database_password_entry(account: &str) -> Result<keyring::Entry, String> {
    keyring::Entry::new("com.restaurantpos.desktop", account)
        .map_err(|error| format!("Could not access the operating-system credential vault: {error}"))
}

fn versioned_credential_account(role: &str, version: &str) -> String {
    format!("postgresql-{role}-password-{version}")
}

fn delete_credential_if_present(account: &str) {
    if let Ok(entry) = database_password_entry(account) {
        let _ = entry.delete_credential();
    }
}

fn persist_database_config(
    app: &AppHandle,
    config: &RuntimeDatabaseConfig,
) -> Result<(), String> {
    let directory = app.path().app_config_dir().map_err(|error| error.to_string())?;
    fs::create_dir_all(&directory).map_err(|error| error.to_string())?;
    let file_path = directory.join("database.json");
    let temporary_path = directory.join("database.json.tmp");
    let backup_path = directory.join("database.json.bak");

    let previous_config = fs::read(&file_path)
        .ok()
        .and_then(|bytes| serde_json::from_slice::<DatabaseConfigFile>(&bytes).ok());
    let previous_version = previous_config
        .as_ref()
        .and_then(|previous| previous.credential_version.clone());

    let credential_version = generate_local_token();
    let runtime_account = versioned_credential_account("runtime", &credential_version);
    let migrator_account = versioned_credential_account("migrator", &credential_version);

    let file_config = DatabaseConfigFile {
        host: config.host.clone(),
        port: config.port,
        database: config.database.clone(),
        runtime_username: Some(config.runtime_username.clone()),
        migrator_username: Some(config.migrator_username.clone()),
        credential_version: Some(credential_version.clone()),
        username: None,
    };
    let bytes = serde_json::to_vec_pretty(&file_config).map_err(|error| error.to_string())?;
    fs::write(&temporary_path, bytes).map_err(|error| error.to_string())?;

    // Save both secrets under a new generation first. The active database.json
    // continues to reference the old pair until both writes have succeeded.
    let runtime_entry = database_password_entry(&runtime_account)?;
    if let Err(error) = runtime_entry.set_password(&config.runtime_password) {
        let _ = fs::remove_file(&temporary_path);
        return Err(format!("Could not store the runtime database password securely: {error}"));
    }

    let migrator_entry = match database_password_entry(&migrator_account) {
        Ok(entry) => entry,
        Err(error) => {
            let _ = runtime_entry.delete_credential();
            let _ = fs::remove_file(&temporary_path);
            return Err(error);
        }
    };
    if let Err(error) = migrator_entry.set_password(&config.migrator_password) {
        let _ = runtime_entry.delete_credential();
        let _ = fs::remove_file(&temporary_path);
        return Err(format!("Could not store the migrator database password securely: {error}"));
    }

    // Swap the config only after both OS-vault writes have completed. If the
    // filesystem swap fails, keep the old config and remove the unused new pair.
    if backup_path.exists() {
        fs::remove_file(&backup_path).map_err(|error| {
            let _ = runtime_entry.delete_credential();
            let _ = migrator_entry.delete_credential();
            let _ = fs::remove_file(&temporary_path);
            format!("Could not clear the previous database configuration backup: {error}")
        })?;
    }
    let had_previous = file_path.exists();
    if had_previous {
        if let Err(error) = fs::rename(&file_path, &backup_path) {
            let _ = runtime_entry.delete_credential();
            let _ = migrator_entry.delete_credential();
            let _ = fs::remove_file(&temporary_path);
            return Err(format!("Could not stage the previous database configuration: {error}"));
        }
    }
    if let Err(error) = fs::rename(&temporary_path, &file_path) {
        if had_previous {
            let _ = fs::rename(&backup_path, &file_path);
        }
        let _ = runtime_entry.delete_credential();
        let _ = migrator_entry.delete_credential();
        let _ = fs::remove_file(&temporary_path);
        return Err(format!("Could not activate the new database configuration: {error}"));
    }

    // The new generation is active. Remove superseded OS-vault entries only
    // after the file points to the new pair; cleanup failures do not invalidate
    // the newly committed configuration.
    if let Some(version) = previous_version {
        delete_credential_if_present(&versioned_credential_account("runtime", &version));
        delete_credential_if_present(&versioned_credential_account("migrator", &version));
    } else if previous_config.is_some() {
        // Prior builds used fixed account names before versioned credential pairs.
        delete_credential_if_present("postgresql-runtime-password");
        delete_credential_if_present("postgresql-migrator-password");
    }

    let _ = fs::remove_file(&backup_path);
    Ok(())
}

fn load_database_config(app: &AppHandle) -> Result<Option<RuntimeDatabaseConfig>, String> {
    let directory = app.path().app_config_dir().map_err(|error| error.to_string())?;
    let file_path = directory.join("database.json");
    let backup_path = directory.join("database.json.bak");
    if !file_path.exists() && backup_path.exists() {
        fs::rename(&backup_path, &file_path).map_err(|error| error.to_string())?;
    }
    if !file_path.exists() {
        return Ok(None);
    }
    let bytes = fs::read(&file_path).map_err(|error| error.to_string())?;
    let file_config: DatabaseConfigFile = serde_json::from_slice(&bytes)
        .map_err(|error| format!("The saved database configuration is invalid: {error}"))?;

    // Older single-role settings are intentionally not auto-started. Require the owner
    // to provision separate roles and enter both secrets before the API can start.
    let (Some(runtime_username), Some(migrator_username)) =
        (file_config.runtime_username, file_config.migrator_username)
    else {
        return Ok(None);
    };

    let (runtime_account, migrator_account) = match file_config.credential_version.as_deref() {
        Some(version) if !version.is_empty() && version.len() <= 128 => (
            versioned_credential_account("runtime", version),
            versioned_credential_account("migrator", version),
        ),
        Some(_) => return Err("The saved database credential version is invalid.".to_string()),
        None => (
            // Compatibility with role-split configurations produced before credential versioning.
            "postgresql-runtime-password".to_string(),
            "postgresql-migrator-password".to_string(),
        ),
    };
    let runtime_password = database_password_entry(&runtime_account)?
        .get_password()
        .map_err(|error| format!("The runtime database password is unavailable in the OS credential vault: {error}"))?;
    let migrator_password = database_password_entry(&migrator_account)?
        .get_password()
        .map_err(|error| format!("The migrator database password is unavailable in the OS credential vault: {error}"))?;

    validate_database_config(
        &file_config.host,
        file_config.port,
        &file_config.database,
        &runtime_username,
        &runtime_password,
        &migrator_username,
        &migrator_password,
    ).map(Some)
}

#[tauri::command]
fn database_config_status(state: State<'_, PosApiState>) -> DatabaseConfigStatus {
    match state.database_config.lock() {
        Ok(config) => match config.as_ref() {
            Some(config) => DatabaseConfigStatus {
                configured: true,
                host: Some(config.host.clone()),
                port: Some(config.port),
                database: Some(config.database.clone()),
                runtime_username: Some(config.runtime_username.clone()),
                migrator_username: Some(config.migrator_username.clone()),
            },
            None => DatabaseConfigStatus {
                configured: false,
                host: None,
                port: None,
                database: None,
                runtime_username: None,
                migrator_username: None,
            },
        },
        Err(_) => DatabaseConfigStatus {
            configured: false,
            host: None,
            port: None,
            database: None,
            runtime_username: None,
            migrator_username: None,
        },
    }
}

#[tauri::command(rename_all = "camelCase")]
fn configure_database(
    app: AppHandle,
    state: State<'_, PosApiState>,
    host: String,
    port: u16,
    database: String,
    runtime_username: String,
    runtime_password: String,
    migrator_username: String,
    migrator_password: String,
) -> Result<DatabaseConfigStatus, String> {
    let config = validate_database_config(
        &host, port, &database,
        &runtime_username, &runtime_password,
        &migrator_username, &migrator_password,
    )?;
    persist_database_config(&app, &config)?;

    {
        let mut child = state.child.lock().map_err(|_| "Local API process lock is unavailable.".to_string())?;
        if let Some(mut running) = child.take() {
            let _ = running.kill();
            let _ = running.wait();
        }
        match start_local_api(&app, &state.token, &config) {
            Ok(process) => *child = Some(process),
            Err(error) => {
                if let Ok(mut startup_error) = state.startup_error.lock() {
                    *startup_error = Some(error.clone());
                }
                return Err(error);
            }
        }
    }
    *state.database_config.lock().map_err(|_| "Database configuration lock is unavailable.".to_string())? = Some(config.clone());
    *state.startup_error.lock().map_err(|_| "Startup state lock is unavailable.".to_string())? = None;

    Ok(DatabaseConfigStatus {
        configured: true,
        host: Some(config.host),
        port: Some(config.port),
        database: Some(config.database),
        runtime_username: Some(config.runtime_username),
        migrator_username: Some(config.migrator_username),
    })
}

#[tauri::command]
async fn api_status(state: State<'_, PosApiState>) -> Result<ApiStatus, String> {
    if let Ok(error) = state.startup_error.lock() {
        if let Some(message) = error.as_ref() {
            return Ok(ApiStatus {
                available: false,
                message: message.clone(),
            });
        }
    }

    let health = state.client
        .get(format!("{API_BASE_URL}/actuator/health"))
        .timeout(Duration::from_secs(2))
        .send()
        .await;

    let status = match health {
        Ok(response) if response.status().is_success() => {
            let authenticated = state.client
                .get(format!("{API_BASE_URL}/api/v1/auth/setup-status"))
                .header("X-POS-Local-Token", &state.token)
                .timeout(Duration::from_secs(2))
                .send()
                .await;

            match authenticated {
                Ok(response) if response.status().is_success() => ApiStatus {
                    available: true,
                    message: "Local API and database are ready".to_string(),
                },
                Ok(response) => ApiStatus {
                    available: false,
                    message: format!("Local API authentication check returned HTTP {}", response.status()),
                },
                Err(_) => ApiStatus {
                    available: false,
                    message: "Local API authentication check failed".to_string(),
                },
            }
        }
        Ok(response) => ApiStatus {
            available: false,
            message: format!("Local API health check returned HTTP {}", response.status()),
        },
        Err(_) => ApiStatus {
            available: false,
            message: "Local API is starting or the local database is unavailable".to_string(),
        },
    };

    Ok(status)
}

#[tauri::command]
async fn pos_api_request(
    state: State<'_, PosApiState>,
    method: String,
    path: String,
    body: Option<Value>,
    idempotency_key: Option<String>,
    session_token: Option<String>,
) -> Result<Value, String> {
    if !path.starts_with("/api/v1/")
        || path.contains("..")
        || path.contains("://")
        || path.contains('#')
    {
        return Err("Only relative /api/v1/ endpoints are allowed.".to_string());
    }

    let method = match method.to_ascii_uppercase().as_str() {
        "GET" => Method::GET,
        "POST" => Method::POST,
        "PUT" => Method::PUT,
        "PATCH" => Method::PATCH,
        "DELETE" => Method::DELETE,
        _ => return Err("Unsupported local API method.".to_string()),
    };

    let mut request = state.client
        .request(method, format!("{API_BASE_URL}{path}"))
        .header("X-POS-Local-Token", &state.token)
        .header("Accept", "application/json")
        .timeout(Duration::from_secs(15));

    if let Some(key) = idempotency_key {
        if key.trim().is_empty() || key.len() > 128 {
            return Err("Idempotency-Key must contain 1 to 128 characters.".to_string());
        }
        request = request.header("Idempotency-Key", key);
    }

    if let Some(token) = session_token {
        if token.trim().is_empty() || token.len() > 256 {
            return Err("The local user session token is invalid.".to_string());
        }
        request = request.header("Authorization", format!("Bearer {}", token));
    }

    if let Some(json) = body {
        request = request.json(&json);
    }

    let response = request.send().await.map_err(|error| {
        format!("Local API request failed: {error}")
    })?;
    let status = response.status();
    let text = response.text().await.map_err(|error| error.to_string())?;
    let value = if status == reqwest::StatusCode::NO_CONTENT || text.trim().is_empty() {
        Value::Null
    } else {
        serde_json::from_str::<Value>(&text).unwrap_or_else(|_| {
            serde_json::json!({ "message": text })
        })
    };

    if !status.is_success() {
        let code = value.get("code").and_then(Value::as_str).unwrap_or("LOCAL_API_ERROR");
        let detail = value.get("detail")
            .or_else(|| value.get("message"))
            .and_then(Value::as_str)
            .unwrap_or("The local API rejected the request.");
        return Err(format!("HTTP {} [{}]: {}", status.as_u16(), code, detail));
    }
    Ok(value)
}

fn main() {
    let token = generate_local_token();
    let token_for_setup = token.clone();

    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|_app, _argv, _cwd| {}))
        .setup(move |app| {
            let (loaded_config, configuration_error) = match load_database_config(app.handle()) {
                Ok(config) => (config, None),
                Err(error) => (None, Some(error)),
            };
            let (database_config, child, startup_error) = match loaded_config {
                Some(config) => {
                    match start_local_api(app.handle(), &token_for_setup, &config) {
                        Ok(process) => (Some(config), Some(process), None),
                        Err(error) => (Some(config), None, Some(error)),
                    }
                }
                None => (
                    None,
                    None,
                    Some(configuration_error.unwrap_or_else(|| {
                        "Configure a local PostgreSQL database to finish first-time setup.".to_string()
                    })),
                ),
            };

            let client = Client::builder()
                .connect_timeout(Duration::from_secs(2))
                .build()
                .map_err(|error| std::io::Error::other(error.to_string()))?;

            app.manage(PosApiState {
                client,
                token: token_for_setup.clone(),
                child: Mutex::new(child),
                startup_error: Mutex::new(startup_error),
                database_config: Mutex::new(database_config),
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            api_status,
            pos_api_request,
            database_config_status,
            configure_database,
        ])
        .build(tauri::generate_context!())
        .expect("failed to build Restaurant POS desktop application");

    app.run(|handle, event| {
        if let tauri::RunEvent::Exit = event {
            if let Some(state) = handle.try_state::<PosApiState>() {
                if let Ok(mut child) = state.child.lock() {
                    if let Some(process) = child.as_mut() {
                        let _ = process.kill();
                        let _ = process.wait();
                    }
                }
            }
        }
    });
}


#[cfg(test)]
mod database_config_tests {
    use super::validate_database_config;

    fn valid_config(host: &str) -> bool {
        validate_database_config(
            host, 5432, "restaurant_pos",
            "restaurant_pos_runtime", "runtime-secret",
            "restaurant_pos_migrator", "migrator-secret",
        ).is_ok()
    }

    #[test]
    fn accepts_only_loopback_database_connections() {
        assert!(valid_config("127.0.0.1"));
        assert!(valid_config("localhost"));
        assert!(!valid_config("db.example.com"));
    }

    #[test]
    fn rejects_invalid_or_shared_postgres_roles_and_passwords() {
        assert!(validate_database_config(
            "127.0.0.1", 5432, "bad-name",
            "restaurant_pos_runtime", "runtime-secret",
            "restaurant_pos_migrator", "migrator-secret",
        ).is_err());
        assert!(validate_database_config(
            "127.0.0.1", 5432, "restaurant_pos",
            "bad user", "runtime-secret",
            "restaurant_pos_migrator", "migrator-secret",
        ).is_err());
        assert!(validate_database_config(
            "127.0.0.1", 5432, "restaurant_pos",
            "restaurant_pos_runtime", "runtime-secret",
            "restaurant_pos_runtime", "migrator-secret",
        ).is_err());
        assert!(validate_database_config(
            "127.0.0.1", 5432, "restaurant_pos",
            "restaurant_pos_runtime", "",
            "restaurant_pos_migrator", "migrator-secret",
        ).is_err());
        assert!(validate_database_config(
            "127.0.0.1", 5432, "restaurant_pos",
            "restaurant_pos_runtime", "same-secret",
            "restaurant_pos_migrator", "same-secret",
        ).is_err());
    }

    #[test]
    fn bundled_java_path_is_stable_for_windows_and_unix() {
        use std::path::PathBuf;
        assert_eq!(
            super::bundled_java_path(std::path::Path::new("resources"), true),
            PathBuf::from("resources/jre/bin/java.exe")
        );
        assert_eq!(
            super::bundled_java_path(std::path::Path::new("resources"), false),
            PathBuf::from("resources/jre/bin/java")
        );
    }
}
