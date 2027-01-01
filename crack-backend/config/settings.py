import os
from pathlib import Path

from django.core.exceptions import ImproperlyConfigured

from .environment import CHANNELS, environment, validate_boundary
from .security import allowed_hosts, database_config, flag, networks, validate_services

BASE_DIR = Path(__file__).resolve().parent.parent
DEBUG = flag("DJANGO_DEBUG")
CRACK_ENV = environment(DEBUG)
SECRET_KEY = os.getenv("DJANGO_SECRET_KEY", "local-build-key" if DEBUG else "")
if not DEBUG and (
    len(SECRET_KEY) < 50
    or len(set(SECRET_KEY)) < 5
    or SECRET_KEY.startswith(("local-", "django-insecure-"))
):
    raise ImproperlyConfigured("Set a strong DJANGO_SECRET_KEY of at least 50 characters.")
ALLOWED_HOSTS = allowed_hosts(DEBUG)
REGISTRATION_NETWORKS = networks("REGISTRATION_CIDRS", default="0.0.0.0/0,::/0" if DEBUG else "")
TRUSTED_PROXIES = networks("TRUSTED_PROXY_CIDRS")
if flag("TRUST_TLS_PROXY") != bool(TRUSTED_PROXIES) or any(
    net.prefixlen == 0 for net in TRUSTED_PROXIES
):
    raise ImproperlyConfigured("TRUST_TLS_PROXY=1 requires a restricted TRUSTED_PROXY_CIDRS.")
if TRUSTED_PROXIES and DEBUG:
    raise ImproperlyConfigured("Disable debug before enabling proxy trust.")
if not DEBUG:
    for name in ("DATABASE_URL", "REDIS_URL", "CHANNEL_PREFIX"):
        if not os.getenv(name, "").strip():
            raise ImproperlyConfigured(f"{name} is required outside debug mode.")
ROOT_URLCONF = "config.urls"
ASGI_APPLICATION = "config.asgi.application"
USE_TZ = True
TIME_ZONE = "UTC"
DEFAULT_AUTO_FIELD = "django.db.models.BigAutoField"
INSTALLED_APPS = [
    "django.contrib.admin",
    "django.contrib.auth",
    "django.contrib.contenttypes",
    "django.contrib.sessions",
    "django.contrib.messages",
    "django.contrib.staticfiles",
    "rest_framework",
    "drf_spectacular",
    "drf_spectacular_sidecar",
    "channels",
    "accounts",
    "conversations",
    "safety",
]
MIDDLEWARE = [
    "common.proxy.ProxyBoundary",
    "django.middleware.security.SecurityMiddleware",
    "whitenoise.middleware.WhiteNoiseMiddleware",
    "common.logging.RequestLog",
    "django.contrib.sessions.middleware.SessionMiddleware",
    "django.middleware.common.CommonMiddleware",
    "django.middleware.csrf.CsrfViewMiddleware",
    "django.contrib.auth.middleware.AuthenticationMiddleware",
    "django.contrib.messages.middleware.MessageMiddleware",
    "django.middleware.clickjacking.XFrameOptionsMiddleware",
]
TEMPLATES = [
    {
        "BACKEND": "django.template.backends.django.DjangoTemplates",
        "APP_DIRS": True,
        "OPTIONS": {
            "context_processors": [
                "django.template.context_processors.request",
                "django.contrib.auth.context_processors.auth",
                "django.contrib.messages.context_processors.messages",
            ]
        },
    }
]
STATIC_URL = "/static/"
STATIC_ROOT = BASE_DIR / "staticfiles"
if not DEBUG:
    SECURE_SSL_REDIRECT = True
    SESSION_COOKIE_SECURE = True
    CSRF_COOKIE_SECURE = True
    SECURE_HSTS_SECONDS = 31536000
    SECURE_HSTS_INCLUDE_SUBDOMAINS = flag("HSTS_SUBDOMAINS")
    SECURE_HSTS_PRELOAD = flag("HSTS_PRELOAD")
    if TRUSTED_PROXIES:
        SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
DATABASES = {
    "default": database_config(os.environ["DATABASE_URL"])
    if os.getenv("DATABASE_URL")
    else {
        "ENGINE": "django.db.backends.postgresql",
        "NAME": "crack",
        "USER": "crack",
        "PASSWORD": os.getenv("POSTGRES_PASSWORD", ""),
        "HOST": os.getenv("POSTGRES_HOST", "127.0.0.1"),
        "PORT": os.getenv("POSTGRES_PORT", "55432"),
    }
}
REDIS_URL = os.getenv("REDIS_URL", "redis://127.0.0.1:56379/0")
validate_boundary(
    CRACK_ENV, ALLOWED_HOSTS, SECRET_KEY, DATABASES["default"], REDIS_URL, TRUSTED_PROXIES
)
if not DEBUG:
    validate_services(ALLOWED_HOSTS, DATABASES["default"], REDIS_URL, REGISTRATION_NETWORKS)
    DATABASES["default"].setdefault("OPTIONS", {})["connect_timeout"] = 3
CHANNEL_LAYERS = {
    "default": {
        "BACKEND": "channels_redis.core.RedisChannelLayer",
        "CONFIG": {
            "hosts": [{"address": REDIS_URL, "socket_connect_timeout": 1, "socket_timeout": 10}],
            "prefix": CHANNELS[CRACK_ENV],
            "expiry": 30,
        },
    }
}
AUTH_USER_MODEL = "accounts.User"
AUTH_PASSWORD_VALIDATORS = [
    {"NAME": "django.contrib.auth.password_validation.UserAttributeSimilarityValidator"},
    {
        "NAME": "django.contrib.auth.password_validation.MinimumLengthValidator",
        "OPTIONS": {"min_length": 10},
    },
    {"NAME": "django.contrib.auth.password_validation.CommonPasswordValidator"},
    {"NAME": "django.contrib.auth.password_validation.NumericPasswordValidator"},
]
ACCESS_SECONDS = 900
REFRESH_SECONDS = 30 * 24 * 3600
SOCKET_RESYNC_SECONDS = 30
DATA_UPLOAD_MAX_MEMORY_SIZE = 65536
REST_FRAMEWORK = {
    "DEFAULT_AUTHENTICATION_CLASSES": ["accounts.authentication.DeviceAuth"],
    "DEFAULT_PERMISSION_CLASSES": ["rest_framework.permissions.IsAuthenticated"],
    "DEFAULT_RENDERER_CLASSES": ["rest_framework.renderers.JSONRenderer"],
    "DEFAULT_PARSER_CLASSES": ["rest_framework.parsers.JSONParser"],
    "DEFAULT_SCHEMA_CLASS": "drf_spectacular.openapi.AutoSchema",
    "DEFAULT_THROTTLE_CLASSES": [
        "rest_framework.throttling.UserRateThrottle",
        "common.throttles.WriteThrottle",
    ],
    "DEFAULT_THROTTLE_RATES": {
        "user": "180/min",
        "write": "30/min",
        "identity": "12/min",
        "refresh": "60/min",
    },
    "EXCEPTION_HANDLER": "common.api.error_response",
    # ProxyBoundary has already validated and normalized REMOTE_ADDR.
    "NUM_PROXIES": 0,
}
SPECTACULAR_SETTINGS = {
    "TITLE": "Crack API",
    "VERSION": "1.0.0",
    "SERVE_INCLUDE_SCHEMA": False,
    "DESCRIPTION": "Authenticate with a Bearer access token. API identifiers are signed 64-bit integers. All dates are UTC.",
    "COMPONENT_SPLIT_REQUEST": True,
    "POSTPROCESSING_HOOKS": [
        "drf_spectacular.hooks.postprocess_schema_enums",
        "common.schema.mobile_contract",
    ],
    "SWAGGER_UI_DIST": "SIDECAR",
    "SWAGGER_UI_FAVICON_HREF": "SIDECAR",
    "SWAGGER_UI_SETTINGS": {"persistAuthorization": False},
}
LOGGING = {
    "version": 1,
    "disable_existing_loggers": False,
    "handlers": {"stdout": {"class": "logging.StreamHandler", "stream": "ext://sys.stdout"}},
    "loggers": {"crack": {"handlers": ["stdout"], "level": "INFO", "propagate": False}},
}

if not DEBUG:
    LOGGING["formatters"] = {"safe": {"()": "common.logging.SafeErrorFormatter"}}
    LOGGING["handlers"]["errors"] = {
        "class": "logging.StreamHandler",
        "formatter": "safe",
    }
    for logger in ("django", "django.server", "daphne"):
        LOGGING["loggers"][logger] = {
            "handlers": ["errors"],
            "level": "WARNING",
            "propagate": False,
        }
