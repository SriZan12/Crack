from django.conf import settings
from django.contrib import admin
from django.urls import include, path
from drf_spectacular.views import SpectacularAPIView, SpectacularSwaggerView

from accounts import views as auth
from common.logging import live, ready
from conversations import views as talk
from safety import views as safety

api = [
    path("auth/register/", auth.RegisterView.as_view()),
    path("auth/login/", auth.LoginView.as_view()),
    path("auth/refresh/", auth.RefreshView.as_view()),
    path("auth/logout/", auth.LogoutView.as_view()),
    path("auth/recover/", auth.RecoverView.as_view()),
    path("me/", auth.MeView.as_view()),
    path("users/<int:pk>/", auth.UserView.as_view()),
    path("me/cracks/", talk.MineView.as_view()),
    path("discover/", talk.DiscoverView.as_view()),
    path("cracks/", talk.RootsView.as_view()),
    path("cracks/<int:pk>/", talk.RootView.as_view()),
    path("cracks/<int:pk>/end/", talk.EndView.as_view()),
    path("cracks/<int:pk>/events/", talk.ChangesView.as_view()),
    path("cracks/<int:pk>/dishes/", talk.DishesView.as_view()),
    path("dishes/<int:pk>/", talk.DishView.as_view()),
    path("dishes/<int:pk>/replies/", talk.RepliesView.as_view()),
    path("hidden/", safety.HiddenView.as_view()),
    path("hidden/<int:pk>/", safety.RestoreView.as_view()),
    path("reports/", safety.ReportView.as_view()),
]
urlpatterns = [
    path("api/v1/", include(api)),
    path("health/live/", live),
    path("health/ready/", ready),
]
if settings.DEBUG:
    urlpatterns += [
        path("admin/", admin.site.urls),
        path("api/schema/", SpectacularAPIView.as_view(), name="schema"),
        path("api/docs/", SpectacularSwaggerView.as_view(url_name="schema")),
    ]
handler404 = "common.api.missing"
handler500 = "common.api.failed"
