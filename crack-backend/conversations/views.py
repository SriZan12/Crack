from django.shortcuts import get_object_or_404
from rest_framework import serializers
from rest_framework.response import Response
from rest_framework.views import APIView

from common.api import Page, clean, contract, page, paged

from . import queries, services
from .serializers import (
    ChangePage,
    Discover,
    DiscoverResult,
    FeedPage,
    History,
    Line,
    Publish,
    Reply,
    Root,
    Since,
)

root_page = paged(Root)
line_page = paged(Line)


def request_key(request):
    key = request.headers.get("Idempotency-Key", "")
    try:
        return serializers.UUIDField().run_validation(key)
    except serializers.ValidationError as e:
        raise serializers.ValidationError({"Idempotency-Key": "Send a UUID in this header."}) from e


def with_previews(user, response):
    ids = [row["id"] for row in response.data["results"] if row["direct_count"]]
    response.data["previews"] = Line(queries.previews(user, ids), many=True).data if ids else []
    return response


def listing(request, own):
    params = clean(History, request.query_params)
    qs = queries.roots(request.user)
    if own:
        qs = qs.filter(author=request.user)
    if params["status"] != "all":
        qs = qs.filter(ended_at__isnull=params["status"] == "open")
    response = page(qs, Root, params)
    return response if own else with_previews(request.user, response)


class RootsView(APIView):
    @contract(FeedPage, query=History, operation_id="cracks_list")
    def get(self, request):
        return listing(request, False)

    @contract({201: Root, 200: Root}, body=Publish, key=True)
    def post(self, request):
        root, new = services.create(
            request.user, request_key(request), **clean(Publish, request.data)
        )
        return Response(Root(root).data, status=201 if new else 200)


class MineView(APIView):
    @contract(root_page, query=History, operation_id="my_cracks_list")
    def get(self, request):
        return listing(request, True)


class DiscoverView(APIView):
    @contract(DiscoverResult, query=Discover)
    def get(self, request):
        items = queries.discover(request.user, **clean(Discover, request.query_params))
        return with_previews(request.user, Response({"results": Root(items, many=True).data}))


class RootView(APIView):
    @contract(Root)
    def get(self, request, pk):
        return Response(Root(queries.visible_root(request.user, pk)).data)


class EndView(APIView):
    @contract(Root)
    def post(self, request, pk):
        return Response(Root(services.end(request.user, pk)).data)


class DishesView(APIView):
    @contract(line_page, query=Page, operation_id="direct_dishes")
    def get(self, request, pk):
        root = queries.visible_root(request.user, pk)
        rows = queries.lines(request.user).filter(crack=root, parent=None)
        return page(rows, Line, clean(Page, request.query_params))

    @contract({201: Line, 200: Line}, body=Reply, key=True)
    def post(self, request, pk):
        line, new = services.answer(
            request.user, pk, request_key(request), **clean(Reply, request.data)
        )
        return Response(Line(line).data, status=201 if new else 200)


class DishView(APIView):
    @contract(Line)
    def get(self, request, pk):
        return Response(Line(get_object_or_404(queries.lines(request.user), pk=pk)).data)


class RepliesView(APIView):
    @contract(line_page, query=Page, operation_id="branch_replies")
    def get(self, request, pk):
        parent = get_object_or_404(queries.lines(request.user), pk=pk)
        rows = queries.lines(request.user).filter(crack_id=parent.crack_id, parent=parent)
        return page(rows, Line, clean(Page, request.query_params))


class ChangesView(APIView):
    @contract(ChangePage, query=Since)
    def get(self, request, pk):
        return Response(
            queries.events(
                queries.visible_root(request.user, pk), **clean(Since, request.query_params)
            )
        )
